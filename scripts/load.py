"""Local concurrency smoke test. Creates one isolated account and a chat per worker."""
import concurrent.futures
import json
import statistics
import sys
import time
import urllib.request
import uuid

base = "http://127.0.0.1:8080/api/v1/"
headers = {"Content-Type": "application/json"}


def post(path, data):
    request = urllib.request.Request(base + path, json.dumps(data).encode(), headers)
    with urllib.request.urlopen(request, timeout=30) as response:
        return json.loads(response.read() or b'null')


def track(_):
    chat = "conversations/" + post("conversations", {})["id"]
    start = time.monotonic()
    post(chat + "/messages", {"clientMessageId": "track", "content": "Track order 1001"})
    with urllib.request.urlopen(urllib.request.Request(base + chat, headers=headers), timeout=30) as result:
        messages = json.load(result)["messages"]
        if len(messages) != 2 or "PROCESSING" not in messages[-1]["content"]:
            raise ValueError("Unexpected track response")
    return time.monotonic() - start


if __name__ == "__main__":
    count = int(sys.argv[1]) if len(sys.argv) > 1 else 10
    if not 2 <= count <= 25:
        raise SystemExit("Use 2 to 25 workers to stay below the local rate limit")
    session = post("auth/register", {"email": f"{uuid.uuid4()}@example.org", "password": str(uuid.uuid4())})
    headers["Authorization"] = "Bearer " + session["accessToken"]
    with concurrent.futures.ThreadPoolExecutor(max_workers=count) as workers:
        samples = list(workers.map(track, range(count)))
    print(f"{count} chats passed, median {statistics.median(samples):.3f}s, max {max(samples):.3f}s")
