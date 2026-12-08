#!/usr/bin/env python3
"""Simulated TVs for testing the app's casting code without hardware.

  fake_tvs.py <workdir>

Starts, on 127.0.0.1:
  * a Google Cast receiver (TLS, port 18009) that decodes messages with
    Google's protobuf library and a CastMessage schema built here,
  * a DLNA media renderer (description at http://127.0.0.1:18200/desc.xml),
  * a Roku player (http://127.0.0.1:18060),
  * an SSDP responder on 127.0.0.1:11900 announcing the DLNA TV and the Roku,
and logs everything each one receives at http://127.0.0.1:18300/log (JSON).
An original file (/files/...) named "fail-me" is refused, to exercise the app's fallback.
"""
import json, os, socket, ssl, struct, subprocess, sys, threading, xml.dom.minidom
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import urlparse, parse_qs
from google.protobuf import descriptor_pb2, descriptor_pool, message_factory

LOG = {"cast": [], "dlna": [], "roku": [], "ssdp": []}
lock = threading.Lock()


def log(dev, entry):
    with lock:
        LOG[dev].append(entry)


# ---- Google Cast ---------------------------------------------------------------

def cast_message_class():
    f = descriptor_pb2.FileDescriptorProto(name="cast_channel.proto", package="extensions.api.cast_channel", syntax="proto2")
    m = f.message_type.add(name="CastMessage")
    pv = m.enum_type.add(name="ProtocolVersion"); pv.value.add(name="CASTV2_1_0", number=0)
    pt = m.enum_type.add(name="PayloadType"); pt.value.add(name="STRING", number=0); pt.value.add(name="BINARY", number=1)
    F = descriptor_pb2.FieldDescriptorProto
    def add(name, num, typ, label, type_name=None):
        fd = m.field.add(name=name, number=num, type=typ, label=label)
        if type_name: fd.type_name = type_name
    add("protocol_version", 1, F.TYPE_ENUM, F.LABEL_REQUIRED, ".extensions.api.cast_channel.CastMessage.ProtocolVersion")
    add("source_id", 2, F.TYPE_STRING, F.LABEL_REQUIRED)
    add("destination_id", 3, F.TYPE_STRING, F.LABEL_REQUIRED)
    add("namespace", 4, F.TYPE_STRING, F.LABEL_REQUIRED)
    add("payload_type", 5, F.TYPE_ENUM, F.LABEL_REQUIRED, ".extensions.api.cast_channel.CastMessage.PayloadType")
    add("payload_utf8", 6, F.TYPE_STRING, F.LABEL_OPTIONAL)
    add("payload_binary", 7, F.TYPE_BYTES, F.LABEL_OPTIONAL)
    pool = descriptor_pool.DescriptorPool(); pool.Add(f)
    return message_factory.GetMessageClass(pool.FindMessageTypeByName("extensions.api.cast_channel.CastMessage"))


CastMessage = cast_message_class()


def cast_session(conn):
    state = {"app": None, "media": None, "volume": 0.5}

    def send(src, dst, ns, payload):
        m = CastMessage(protocol_version=0, source_id=src, destination_id=dst, namespace=ns, payload_type=0, payload_utf8=json.dumps(payload))
        b = m.SerializeToString()
        conn.sendall(struct.pack(">I", len(b)) + b)

    def recv_exact(n):
        d = b""
        while len(d) < n:
            c = conn.recv(n - len(d))
            if not c: raise EOFError
            d += c
        return d

    def receiver_status(rid):
        apps = []
        if state["app"]:
            apps = [{"appId": "CC1AD845", "displayName": "Default Media Receiver", "sessionId": "sess-1", "transportId": "web-5", "namespaces": [{"name": "urn:x-cast:com.google.cast.media"}]}]
        return {"type": "RECEIVER_STATUS", "requestId": rid, "status": {"applications": apps, "volume": {"level": state["volume"], "muted": False}}}

    def media_status(rid):
        st = [] if not state["media"] else [dict(state["media"])]
        return {"type": "MEDIA_STATUS", "requestId": rid, "status": st}

    send("receiver-0", "*", "urn:x-cast:com.google.cast.tp.heartbeat", {"type": "PING"})
    try:
        while True:
            (n,) = struct.unpack(">I", recv_exact(4))
            m = CastMessage(); m.ParseFromString(recv_exact(n))  # strict: rejects malformed protobuf
            p = json.loads(m.payload_utf8)
            log("cast", {"src": m.source_id, "dst": m.destination_id, "ns": m.namespace, "payload": p, "version": m.protocol_version})
            t, rid = p.get("type"), p.get("requestId", 0)
            ns = m.namespace
            if ns.endswith("heartbeat") and t == "PING":
                send(m.destination_id, m.source_id, ns, {"type": "PONG"})
            elif ns.endswith("receiver"):
                if t == "LAUNCH":
                    state["app"] = p.get("appId")
                if t == "STOP":
                    state["app"] = None; state["media"] = None
                if t == "SET_VOLUME":
                    state["volume"] = p["volume"]["level"]
                send("receiver-0", m.source_id, ns, receiver_status(rid))
            elif ns.endswith("media"):
                if m.destination_id != "web-5":
                    continue
                if t == "LOAD":
                    url = p["media"]["contentId"]
                    if "fail-me" in url and "/files/" in url:
                        send("web-5", m.source_id, ns, {"type": "LOAD_FAILED", "requestId": rid}); continue
                    state["media"] = {"mediaSessionId": 7, "playerState": "PLAYING", "currentTime": 0, "media": {"contentId": url, "duration": 120.5}}
                elif state["media"] and t in ("PLAY", "PAUSE", "SEEK"):
                    state["media"]["playerState"] = "PAUSED" if t == "PAUSE" else "PLAYING"
                    if t == "SEEK": state["media"]["currentTime"] = p["currentTime"]
                    state["media"].pop("media", None)  # later statuses often omit media
                send("web-5", m.source_id, ns, media_status(rid))
    except (EOFError, ConnectionError, ssl.SSLError, OSError):
        pass


def run_cast(workdir):
    crt, key = os.path.join(workdir, "cast.crt"), os.path.join(workdir, "cast.key")
    if not os.path.exists(crt):
        subprocess.run(["openssl", "req", "-x509", "-newkey", "rsa:2048", "-nodes", "-days", "2", "-subj", "/CN=fake-cast",
                        "-keyout", key, "-out", crt], check=True, capture_output=True)
    ctx = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER); ctx.load_cert_chain(crt, key)
    srv = socket.socket(); srv.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1); srv.bind(("127.0.0.1", 18009)); srv.listen()
    while True:
        c, _ = srv.accept()
        try:
            sc = ctx.wrap_socket(c, server_side=True)
        except ssl.SSLError:
            continue
        threading.Thread(target=cast_session, args=(sc,), daemon=True).start()


# ---- DLNA ------------------------------------------------------------------------

DESC = """<?xml version="1.0"?><root xmlns="urn:schemas-upnp-org:device-1-0"><specVersion><major>1</major><minor>0</minor></specVersion>
<device><deviceType>urn:schemas-upnp-org:device:MediaRenderer:1</deviceType><friendlyName>Living Room TV</friendlyName>
<manufacturer>Fake</manufacturer><UDN>uuid:fake-dlna-1</UDN><serviceList>
<service><serviceType>urn:schemas-upnp-org:service:RenderingControl:1</serviceType><serviceId>urn:upnp-org:serviceId:RenderingControl</serviceId><controlURL>/ctl/rc</controlURL></service>
<service><serviceType>urn:schemas-upnp-org:service:AVTransport:1</serviceType><serviceId>urn:upnp-org:serviceId:AVTransport</serviceId><controlURL>ctl/avt</controlURL></service>
</serviceList></device></root>"""

dlna = {"uri": "", "state": "NO_MEDIA_PRESENT", "volume": 20, "pos": "0:00:00"}


def soap_reply(action, inner=""):
    return ('<?xml version="1.0"?><s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/">'
            f'<s:Body><u:{action}Response xmlns:u="urn:schemas-upnp-org:service:AVTransport:1">{inner}</u:{action}Response></s:Body></s:Envelope>')


def soap_fault(code, desc):
    return ('<?xml version="1.0"?><s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/"><s:Body><s:Fault><faultcode>s:Client</faultcode><faultstring>UPnPError</faultstring>'
            f'<detail><UPnPError xmlns="urn:schemas-upnp-org:control-1-0"><errorCode>{code}</errorCode><errorDescription>{desc}</errorDescription></UPnPError></detail></s:Fault></s:Body></s:Envelope>')


class Dlna(BaseHTTPRequestHandler):
    def log_message(self, *a): pass

    def reply(self, code, body, ctype="text/xml; charset=utf-8"):
        b = body.encode(); self.send_response(code); self.send_header("Content-Type", ctype); self.send_header("Content-Length", str(len(b))); self.end_headers(); self.wfile.write(b)

    def do_GET(self):
        if self.path == "/desc.xml": return self.reply(200, DESC)
        self.reply(404, "")

    def do_POST(self):
        body = self.rfile.read(int(self.headers.get("Content-Length", 0))).decode()
        action = self.headers.get("SOAPAction", "").strip('"').split("#")[-1]
        doc = xml.dom.minidom.parseString(body)  # must be well-formed
        args = {}
        for el in doc.getElementsByTagName("u:" + action)[0].childNodes:
            if el.nodeType == el.ELEMENT_NODE:
                args[el.tagName] = "".join(t.data for t in el.childNodes if t.nodeType in (t.TEXT_NODE, t.CDATA_SECTION_NODE))
        entry = {"path": self.path, "action": action, "args": args}
        if action == "SetAVTransportURI":
            meta = xml.dom.minidom.parseString(args["CurrentURIMetaData"])  # DIDL must be well-formed after unescaping
            entry["class"] = meta.getElementsByTagName("upnp:class")[0].firstChild.data
            entry["protocolInfo"] = meta.getElementsByTagName("res")[0].getAttribute("protocolInfo")
            entry["title"] = meta.getElementsByTagName("dc:title")[0].firstChild.data
        log("dlna", entry)
        if action == "SetAVTransportURI":
            if "fail-me" in args["CurrentURI"] and "/files/" in args["CurrentURI"]:
                return self.reply(500, soap_fault(714, "Illegal MIME-type"))
            dlna["uri"], dlna["state"] = args["CurrentURI"], "STOPPED"
            return self.reply(200, soap_reply(action))
        if action == "Play":
            dlna["state"] = "PLAYING" if dlna["uri"] else "NO_MEDIA_PRESENT"
        elif action == "Pause":
            dlna["state"] = "PAUSED_PLAYBACK"
        elif action == "Stop":
            if dlna["state"] == "NO_MEDIA_PRESENT": return self.reply(500, soap_fault(701, "Transition not available"))
            dlna["state"] = "STOPPED"
        elif action == "Seek":
            dlna["pos"] = args["Target"]
        elif action == "GetTransportInfo":
            return self.reply(200, soap_reply(action, f"<CurrentTransportState>{dlna['state']}</CurrentTransportState><CurrentTransportStatus>OK</CurrentTransportStatus><CurrentSpeed>1</CurrentSpeed>"))
        elif action == "GetPositionInfo":
            return self.reply(200, soap_reply(action, f"<Track>1</Track><TrackDuration>0:02:00</TrackDuration><RelTime>{dlna['pos']}</RelTime>"))
        elif action == "GetVolume":
            return self.reply(200, soap_reply(action, f"<CurrentVolume>{dlna['volume']}</CurrentVolume>"))
        elif action == "SetVolume":
            dlna["volume"] = int(args["DesiredVolume"])
        self.reply(200, soap_reply(action))


# ---- Roku ------------------------------------------------------------------------

roku = {"state": "none"}


class Roku(BaseHTTPRequestHandler):
    def log_message(self, *a): pass

    def reply(self, code, body):
        b = body.encode(); self.send_response(code); self.send_header("Content-Type", "text/xml"); self.send_header("Content-Length", str(len(b))); self.end_headers(); self.wfile.write(b)

    def do_GET(self):
        if self.path == "/query/device-info":
            return self.reply(200, "<device-info><serial-number>X123</serial-number><model-name>Roku Express</model-name><user-device-name>Bedroom Roku</user-device-name></device-info>")
        if self.path == "/query/media-player":
            return self.reply(200, f'<player error="false" state="{roku["state"]}"><position>15000 ms</position><duration>600000 ms</duration></player>')
        self.reply(404, "")

    def do_POST(self):
        self.rfile.read(int(self.headers.get("Content-Length", 0) or 0))
        u = urlparse(self.path)
        log("roku", {"path": u.path, "query": {k: v[0] for k, v in parse_qs(u.query).items()}})
        if u.path.startswith("/input/15985"): roku["state"] = "play"
        if u.path == "/keypress/Play": roku["state"] = "pause" if roku["state"] == "play" else "play"
        if u.path == "/keypress/Back": roku["state"] = "close"
        self.reply(200, "")


# ---- SSDP and the log ------------------------------------------------------------

def run_ssdp():
    s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM); s.bind(("127.0.0.1", 11900))
    while True:
        data, addr = s.recvfrom(4096)
        text = data.decode(errors="replace")
        st = next((l.split(":", 1)[1].strip() for l in text.split("\r\n") if l.lower().startswith("st:")), "")
        log("ssdp", {"st": st, "man": "ssdp:discover" in text})
        if st == "urn:schemas-upnp-org:device:MediaRenderer:1":
            s.sendto(f"HTTP/1.1 200 OK\r\nCACHE-CONTROL: max-age=1800\r\nLOCATION: http://127.0.0.1:18200/desc.xml\r\nST: {st}\r\nUSN: uuid:fake-dlna-1::{st}\r\n\r\n".encode(), addr)
        elif st == "roku:ecp":
            s.sendto(f"HTTP/1.1 200 OK\r\nCache-Control: max-age=3600\r\nST: roku:ecp\r\nLOCATION: http://127.0.0.1:18060/\r\nUSN: uuid:roku:ecp:X123\r\n\r\n".encode(), addr)


class Log(BaseHTTPRequestHandler):
    def log_message(self, *a): pass

    def do_GET(self):
        with lock:
            b = json.dumps(LOG).encode()
            if self.path == "/reset":
                for k in LOG: LOG[k].clear()
                dlna.update({"uri": "", "state": "NO_MEDIA_PRESENT", "volume": 20, "pos": "0:00:00"})
                roku.update({"state": "none"})
        self.send_response(200); self.send_header("Content-Length", str(len(b))); self.end_headers(); self.wfile.write(b)


if __name__ == "__main__":
    wd = sys.argv[1] if len(sys.argv) > 1 else "."
    threading.Thread(target=run_cast, args=(wd,), daemon=True).start()
    threading.Thread(target=run_ssdp, daemon=True).start()
    for port, h in ((18200, Dlna), (18060, Roku)):
        threading.Thread(target=ThreadingHTTPServer(("127.0.0.1", port), h).serve_forever, daemon=True).start()
    print("fake TVs ready", flush=True)
    ThreadingHTTPServer(("127.0.0.1", 18300), Log).serve_forever()
