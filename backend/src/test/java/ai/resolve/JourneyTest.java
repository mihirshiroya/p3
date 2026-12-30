package ai.resolve;

import java.net.URI;
import java.net.http.*;
import java.util.*;
import java.util.concurrent.*;
import tools.jackson.databind.*;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT)
class JourneyTest {
    @LocalServerPort int port;
    final HttpClient http=HttpClient.newHttpClient();
    final ObjectMapper json=new ObjectMapper();

    String request(String path,String token,Object payload,int expected) throws Exception {
        var builder=HttpRequest.newBuilder(URI.create("http://localhost:"+port+"/api/v1/"+path));
        if(token!=null) builder.header("Authorization","Bearer "+token);
        if(payload!=null) builder.header("Content-Type","application/json")
            .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(payload)));
        var response=http.send(builder.build(),HttpResponse.BodyHandlers.ofString());
        assertEquals(expected,response.statusCode(),path);
        return response.body();
    }
    String register() throws Exception {
        return json.readTree(request("auth/register",null,Map.of("email",UUID.randomUUID()+"@example.org",
            "password",UUID.randomUUID().toString()),200)).get("accessToken").asString();
    }

    HttpResponse<String> auth(String operation,String cookie,Object data,int expected) throws Exception {
        var builder=HttpRequest.newBuilder(URI.create("http://localhost:"+port+"/api/v1/auth/"+operation))
                .header("Content-Type","application/json");
        if(cookie!=null) builder.header("Cookie",cookie);
        var response=http.send(builder.POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(data))).build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(expected,response.statusCode(),operation);
        return response;
    }

    @Test void rotationIsSingleUseAndLogoutRevokesOnlyThatLogin() throws Exception {
        var credentials=Map.of("email",UUID.randomUUID()+"@example.org","password",UUID.randomUUID().toString());
        var first=auth("register",null,credentials,200);
        String cookie=first.headers().firstValue("Set-Cookie").orElseThrow();
        assertTrue(cookie.contains("HttpOnly") && cookie.contains("SameSite=Strict"));
        String original=cookie.split(";")[0];
        var rotated=auth("refresh",original,Map.of(),200);
        var next=rotated.headers().firstValue("Set-Cookie").orElseThrow().split(";")[0];
        assertNotEquals(original,next);
        auth("refresh",original,Map.of(),401);
        var second=auth("login",null,credentials,200);
        String token=json.readTree(first.body()).get("accessToken").asString();
        request("conversations",token,null,200);
        auth("logout",next,Map.of(),200);
        auth("refresh",next,Map.of(),401);
        request("conversations",token,null,401);
        request("conversations",json.readTree(rotated.body()).get("accessToken").asString(),null,401);
        request("conversations",json.readTree(second.body()).get("accessToken").asString(),null,200);
    }

    @Test void ownershipConfirmationAndConcurrentRetries() throws Exception {
        var customer=register();
        var other=register();
        String path="conversations/"+json.readTree(request("conversations",customer,Map.of(),200)).get("id").asString();
        request(path,other,null,404);
        request("tickets",other,null,403);
        request("admin/users",other,null,403);
        var message=Map.of("clientMessageId","one","content","Refund INR 500 for order 1001");
        request(path+"/messages",customer,message,200);
        request(path+"/messages",customer,message,200);
        var history=json.readTree(request(path,customer,null,200)).get("messages");
        assertEquals(2,history.size());
        assertFalse(request("orders/1001",customer,null,200).contains("REFUNDED"));
        String confirm="CONFIRM "+history.get(1).get("confirmation").asString();
        try(var pool=Executors.newVirtualThreadPerTaskExecutor()){
            List<Future<String>> results=new ArrayList<>();
            for(int i=0;i<8;i++) results.add(pool.submit(()->request(path+"/messages",customer,
                Map.of("clientMessageId","two","content",confirm),200)));
            for(var result:results) result.get(20,TimeUnit.SECONDS);
        }
        assertEquals(4,json.readTree(request(path,customer,null,200)).get("messages").size());
        assertTrue(request("orders/1001",customer,null,200).contains("REFUNDED"));
        assertFalse(request("orders/1001",other,null,200).contains("REFUNDED"));
    }
}
