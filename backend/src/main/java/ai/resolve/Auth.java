package ai.resolve;

import java.time.*;
import java.util.*;
import javax.crypto.*;
import jakarta.servlet.http.*;
import org.springframework.context.annotation.*;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.http.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@Configuration
@EnableMethodSecurity
class Security {
    @Bean SecretKey key(@org.springframework.beans.factory.annotation.Value("${resolve.signing.key:}") String secret) throws Exception {
        if(!secret.isBlank()){
            byte[] key=Base64.getDecoder().decode(secret);
            if(key.length!=32) throw new IllegalStateException("Configure a 32-byte base64 signing key");
            return new javax.crypto.spec.SecretKeySpec(key,"HmacSHA256");
        }
        var generator = KeyGenerator.getInstance("HmacSHA256");
        return generator.generateKey();
    }
    @Bean JwtDecoder decoder(SecretKey key,JdbcTemplate db) {
        var verifier=NimbusJwtDecoder.withSecretKey(key).build();
        return token->{
            var jwt=verifier.decode(token);
            if(!active(db,jwt)) throw new BadJwtException("Session ended");
            return jwt;
        };
    }

    static boolean active(JdbcTemplate db,Jwt jwt){
        return jwt.getExpiresAt()!=null && jwt.getExpiresAt().isAfter(Instant.now()) &&
            !db.queryForList("select sid from sessions where sid=? and email=? and expires_at>?",
                jwt.getClaimAsString("sid"),jwt.getSubject(),System.currentTimeMillis()).isEmpty();
    }
    @Bean JwtEncoder encoder(SecretKey key) {
        return new NimbusJwtEncoder(new com.nimbusds.jose.jwk.source.ImmutableSecret<>(key));
    }
    @Bean SecurityFilterChain chain(HttpSecurity http, JdbcTemplate db) throws Exception {
        var converter = new JwtAuthenticationConverter();
        converter.setJwtGrantedAuthoritiesConverter(jwt -> db.query(
            "select role from users where email=?", (rs,i)-> new SimpleGrantedAuthority("ROLE_"+rs.getString(1)), jwt.getSubject()));
        return http.csrf(c->c.disable()).sessionManagement(s->s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .authorizeHttpRequests(a->a.requestMatchers("/api/v1/auth/**","/api/v1/health","/api/v1/live","/error").permitAll()
                .requestMatchers("/api/v1/admin/**","/api/v1/evaluations/**").hasRole("ADMIN")
                .requestMatchers("/api/v1/tickets/**","/api/v1/approvals/**","/api/v1/analytics/**").hasAnyRole("AGENT","SUPERVISOR","ADMIN")
                .anyRequest().authenticated())
            .oauth2ResourceServer(o->o.jwt(j->j.jwtAuthenticationConverter(converter))).build();
    }
}

@RestController
@RequestMapping("/api/v1/auth")
@Transactional
class Auth {
    private final JdbcTemplate db;
    private final JwtEncoder encoder;
    private final BCryptPasswordEncoder passwords = new BCryptPasswordEncoder(11);
    Auth(JdbcTemplate db, JwtEncoder encoder) { this.db=db; this.encoder=encoder; }

    record Credentials(String email,String password){}
    @PostMapping({"/register","/login"})
    Map<String,String> login(@RequestBody Credentials c,HttpServletRequest req,HttpServletResponse res) {
        String email=Objects.toString(c.email(),"").strip().toLowerCase(Locale.ROOT);
        if (!email.matches("[^@\\s]+@[^@\\s]+[.][^@\\s]+") || email.length()>254 ||
            c.password()==null || c.password().length()<8 || c.password().getBytes().length>72)
            throw new ResponseStatusException(BAD_REQUEST);
        if(req.getRequestURI().endsWith("/register")){
            try {
                db.update("insert into users values(?,?,?)",email,passwords.encode(c.password()),"CUSTOMER");
            } catch(org.springframework.dao.DuplicateKeyException e){ throw new ResponseStatusException(CONFLICT); }
        } else {
            var hashes=db.queryForList("select password_hash from users where email=?",String.class,email);
            if(hashes.isEmpty() || !passwords.matches(c.password(),hashes.getFirst()))
                throw new ResponseStatusException(UNAUTHORIZED);
        }
        return issue(email,UUID.randomUUID().toString(),req,res);
    }

    @PostMapping({"/refresh","/logout"})
    Map<String,String> rotate(@CookieValue(defaultValue="") String refresh,HttpServletRequest req,HttpServletResponse res) {
        String hash=digest(refresh);
        var sessions=db.query("select email,sid from sessions where token=? and expires_at>? for update",
            (rs,i)->new String[]{rs.getString(1),rs.getString(2)},hash,System.currentTimeMillis());
        db.update("delete from sessions where token=?",hash);
        if(req.getRequestURI().endsWith("/logout")){
            cookie(req,res,"",0);
            return Map.of();
        }
        if(sessions.isEmpty()) throw new ResponseStatusException(UNAUTHORIZED);
        var family=sessions.getFirst();
        return issue(family[0],family[1]==null?UUID.randomUUID().toString():family[1],req,res);
    }

    @org.springframework.scheduling.annotation.Scheduled(fixedDelay=3600000)
    void expireSessions(){ db.update("delete from sessions where expires_at<=?",System.currentTimeMillis()); }

    private String digest(String token){
        try {return HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(token.getBytes()));}
        catch(Exception e){throw new IllegalStateException(e);}
    }
    private void cookie(HttpServletRequest req,HttpServletResponse res,String value,int seconds){
        res.addHeader("Set-Cookie",ResponseCookie.from("refresh",value).httpOnly(true).secure(req.isSecure())
            .sameSite("Strict").path("/api/v1/auth").maxAge(seconds).build().toString());
    }
    private Map<String,String> issue(String email,String family,HttpServletRequest req,HttpServletResponse res){
        String role=db.queryForObject("select role from users where email=?",String.class,email);
        String token=UUID.randomUUID().toString();
        Instant now=Instant.now();
        db.update("insert into sessions(token,email,expires_at,sid) values(?,?,?,?)",digest(token),email,now.plusSeconds(604800).toEpochMilli(),family);
        cookie(req,res,token,604800);
        var claims=JwtClaimsSet.builder().subject(email).claim("sid",family).issuedAt(now).expiresAt(now.plusSeconds(600)).id(UUID.randomUUID().toString()).build();
        var header=JwsHeader.with(MacAlgorithm.HS256).build();
        return Map.of("accessToken",encoder.encode(JwtEncoderParameters.from(header,claims)).getTokenValue(),"email",email,"role",role);
    }
}
