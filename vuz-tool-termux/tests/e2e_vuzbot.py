import json, threading, time, hmac, hashlib, urllib.request, os, sys
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
os.environ["VUZBOT_HOME"]="/tmp/vb_e2e"
import importlib.util
spec=importlib.util.spec_from_file_location("vuzbot", sys.argv[1]); vb=importlib.util.module_from_spec(spec); spec.loader.exec_module(vb)

sent=[]; updates=[{"update_id":1,"message":{"message_id":1,"from":{"id":111,"is_bot":False},"chat":{"id":111},"text":"xin chào"}},
                  {"update_id":2,"message":{"message_id":2,"from":{"id":999,"is_bot":False},"chat":{"id":999},"text":"hack"}}]
class M(BaseHTTPRequestHandler):
    def log_message(self,*a): pass
    def do_POST(self):
        n=int(self.headers.get("Content-Length",0)); body=json.loads(self.rfile.read(n) or b"{}")
        def out(o):
            b=json.dumps(o).encode(); self.send_response(200); self.send_header("Content-Type","application/json"); self.send_header("Content-Length",str(len(b))); self.end_headers(); self.wfile.write(b)
        if self.path.endswith("/chat/completions"): return out({"choices":[{"message":{"content":"AI: "+body["messages"][-1]["content"]}}]})
        if self.path.endswith("/getUpdates"):
            if updates:
                u=list(updates); updates.clear(); return out({"ok":True,"result":u})
            time.sleep(0.5); return out({"ok":True,"result":[]})
        if self.path.endswith("/sendMessage"): sent.append(("tg",body["chat_id"],body["text"])); return out({"ok":True,"result":{}})
        if self.path.endswith("/deleteWebhook") or self.path.endswith("/setMyCommands"): return out({"ok":True,"result":True})
        if "oa/message/cs" in self.path: sent.append(("zalo",body["recipient"]["user_id"],body["message"]["text"])); return out({"error":0})
        out({"ok":True})
    do_GET=do_POST
srv=ThreadingHTTPServer(("127.0.0.1",0),M); threading.Thread(target=srv.serve_forever,daemon=True).start()
base=f"http://127.0.0.1:{srv.server_address[1]}"
cfg=vb.deep_merge(vb.DEFAULT_CONFIG,{
 "owner_ids":{"telegram":["111"],"zalo":["z1"]},
 "ai":{"base_url":base+"/v1"},
 "telegram":{"enabled":True,"token":"123456:"+"A"*35,"api_base":base,"poll_timeout":1},
 "zalo":{"enabled":True,"app_id":"app","oa_secret_key":"sec","oa_access_token":"tok","api_base":base},
 "webhook":{"enabled":True,"secret":"s3"},
 "gateway":{"host":"127.0.0.1","port":0}})
rt=vb.Runtime(cfg); rt.start(); time.sleep(1.5)
port=rt.gateway.port
def post(path,body,hdr):
    r=urllib.request.Request(f"http://127.0.0.1:{port}{path}",data=body,headers=hdr,method="POST")
    try:
        with urllib.request.urlopen(r,timeout=5) as x: return x.status,x.read().decode()
    except urllib.error.HTTPError as e: return e.code,e.read().decode()
res={}
# webhook ok / bad sig
b=json.dumps({"user":"u","text":"/id","ts":int(time.time())}).encode()
res["hook_bad"]=post("/hook",b,{"X-Signature":"00"})[0]
res["hook_stale"]=post("/hook",(lambda x:x)(json.dumps({"user":"u","text":"/id","ts":1}).encode()),{"X-Signature":hmac.new(b"s3",json.dumps({"user":"u","text":"/id","ts":1}).encode(),hashlib.sha256).hexdigest()})[0]
res["hook_ok"]=post("/hook",b,{"X-Signature":hmac.new(b"s3",b,hashlib.sha256).hexdigest()})[0]
# zalo
ev=json.dumps({"event_name":"user_send_text","timestamp":"1","sender":{"id":"z1"},"message":{"msg_id":"m1","text":"hello zalo"}})
mac=hashlib.sha256(("app"+ev+"1"+"sec").encode()).hexdigest()
res["zalo_ok"]=post("/zalo/webhook",ev.encode(),{"X-ZEvent-Signature":"mac="+mac})[0]
res["zalo_bad"]=post("/zalo/webhook",ev.encode(),{"X-ZEvent-Signature":"mac=00"})[0]
time.sleep(1.5)
print(res); print(sent)
nb=json.dumps({"text":"cảnh báo thử","ts":int(time.time())}).encode()
st,bd=post("/notify",nb,{"X-Signature":hmac.new(b"s3",nb,hashlib.sha256).hexdigest()})
print("notify",st,bd)
print("notify_bad",post("/notify",nb,{"X-Signature":"00"})[0])
time.sleep(0.5); print(sent[-2:])
# CLI notify
import subprocess
cfgp=os.path.join(vb.HOME,"config.json"); vb.write_private_json(cfgp,{"webhook":{"enabled":True,"secret":"s3"},"gateway":{"host":"127.0.0.1","port":port}})
r=subprocess.run([sys.executable,sys.argv[1],"notify","từ","CLI"],capture_output=True,text=True,env=dict(os.environ,VUZBOT_HOME=vb.HOME)); print("cli",r.returncode,r.stdout.strip(),r.stderr.strip())
time.sleep(0.5); print(sent[-2:])
rt.stop()
