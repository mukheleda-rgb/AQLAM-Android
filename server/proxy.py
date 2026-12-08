"""Single-user AQLAM proxy. Run behind HTTPS reverse proxy; never expose port directly."""
import os, json, hmac, re, base64, time
from http.server import BaseHTTPRequestHandler, HTTPServer
from urllib.request import Request, urlopen
from urllib.parse import quote

MAX_BODY = 8_000_000
def validate(data):
    provider = data.get("provider")
    prompt = data.get("prompt")
    image = data.get("image")
    if provider not in ("gemini", "openai") or not isinstance(prompt,str) or not 1 <= len(prompt) <= 60000:
        raise ValueError("invalid request")
    if image is not None:
        if not isinstance(image,str) or len(image)>7_000_000 or not base64.b64decode(image,validate=True).startswith(b"\xff\xd8"):
            raise ValueError("invalid JPEG")
    return provider,prompt,image

def request_json(url, headers, body):
    req=Request(url, data=json.dumps(body).encode(), headers={"Content-Type":"application/json",**headers}, method="POST")
    with urlopen(req,timeout=75) as response:
        return json.loads(response.read(2_000_000))

def generate(provider,prompt,image):
    if provider=="gemini":
        model=os.environ["GEMINI_MODEL"]
        parts=[{"text":prompt}]
        if image: parts.append({"inlineData":{"mimeType":"image/jpeg","data":image}})
        result=request_json("https://generativelanguage.googleapis.com/v1beta/models/"+quote(model,safe="")+":generateContent",
          {"x-goog-api-key":os.environ["GEMINI_API_KEY"]},{"contents":[{"parts":parts}],"generationConfig":{"maxOutputTokens":4096}})
        return "\n".join(p["text"] for c in result.get("candidates",[]) for p in c.get("content",{}).get("parts",[]) if "text" in p and not p.get("thought"))
    parts=[{"type":"input_text","text":prompt}]
    if image: parts.append({"type":"input_image","image_url":"data:image/jpeg;base64,"+image})
    result=request_json("https://api.openai.com/v1/responses",{"Authorization":"Bearer "+os.environ["OPENAI_API_KEY"]},
      {"model":os.environ["OPENAI_MODEL"],"input":[{"role":"user","content":parts}],"max_output_tokens":4096,"store":False})
    return "\n".join(p["text"] for item in result.get("output",[]) for p in item.get("content",[]) if p.get("type")=="output_text")

class Handler(BaseHTTPRequestHandler):
    last=0
    def log_message(self,*args): pass
    def reply(self,status,data):
        body=json.dumps(data,ensure_ascii=False).encode()
        self.send_response(status);self.send_header("Content-Type","application/json; charset=utf-8")
        self.send_header("Cache-Control","no-store");self.send_header("Content-Length",str(len(body)));self.end_headers();self.wfile.write(body)
    def do_POST(self):
        secret=os.environ.get("AQLAM_TOKEN","")
        if self.path!="/ai": return self.reply(404,{"error":"not found"})
        if len(secret)<32 or not hmac.compare_digest(self.headers.get("Authorization","").encode(),("Bearer "+secret).encode()): return self.reply(401,{"error":"unauthorized"})
        if time.monotonic()-Handler.last<3: return self.reply(429,{"error":"rate limit"})
        try:
            size=int(self.headers.get("Content-Length","0"))
            if not 0<size<=MAX_BODY: raise ValueError("size")
            self.connection.settimeout(15)
            args=validate(json.loads(self.rfile.read(size)))
        except Exception: return self.reply(400,{"error":"invalid request"})
        Handler.last=time.monotonic()
        try:
            result=generate(*args)
            if not result: raise ValueError("empty result")
            self.reply(200,{"text":result})
        except Exception: self.reply(502,{"error":"provider unavailable"})

if __name__=="__main__":
    if len(os.environ.get("AQLAM_TOKEN",""))<32: raise SystemExit("Set a random AQLAM_TOKEN, at least 32 characters")
    HTTPServer(("127.0.0.1",8080),Handler).serve_forever()
