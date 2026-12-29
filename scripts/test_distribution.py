"""End-to-end smoke for both packaged JARs. Uses only synthetic H2 files and local HTTP."""
import contextlib
import http.cookiejar
import html.parser
import json
import os
import pathlib
import secrets
import socket
import subprocess
import tempfile
import time
import urllib.parse
import urllib.request

ROOT = pathlib.Path(__file__).resolve().parents[1]
WEB = ROOT / "mig-web/target/mig-web-0.4.0.jar"
BATCH = ROOT / "mig-batch/target/mig-batch-0.4.0.jar"


class Tokens(html.parser.HTMLParser):
    def __init__(self, text):
        super().__init__()
        self.token = None
        self.feed(text)

    def handle_starttag(self, tag, attrs):
        a = dict(attrs)
        if tag == "input" and a.get("name") == "_csrf":
            self.token = a.get("value")


class BrowserSession:
    def __init__(self, base, username, password):
        self.base = base
        self.client = urllib.request.build_opener(
            urllib.request.ProxyHandler({}),
            urllib.request.HTTPCookieProcessor(http.cookiejar.CookieJar()),
        )
        page, _ = self.get("/login")
        self.post("/login", {"username": username, "password": password}, page)
        page, _ = self.get("/contracts")
        assert b"MD " in page, "login or contracts route failed"

    def get(self, path):
        with self.client.open(self.base + path, timeout=15) as r:
            return r.read(), r.geturl()

    def post(self, path, fields, page):
        token = Tokens(page.decode()).token
        assert token, "missing CSRF token"
        fields = {**fields, "_csrf": token}
        request = urllib.request.Request(self.base + path, data=urllib.parse.urlencode(fields).encode())
        with self.client.open(request, timeout=20) as r:
            return r.read(), r.geturl()

    def upload(self, path, page, fields, file):
        token = Tokens(page.decode()).token
        assert token, "missing CSRF token"
        boundary = "MigSmoke" + secrets.token_hex(16)
        data = bytearray()
        for key, value in {**fields, "_csrf": token}.items():
            data.extend(f"--{boundary}\r\nContent-Disposition: form-data; name=\"{key}\"\r\n\r\n{value}\r\n".encode())
        data.extend(f"--{boundary}\r\nContent-Disposition: form-data; name=\"file\"; filename=\"evidence.json\"\r\nContent-Type: application/json\r\n\r\n".encode())
        data.extend(file.read_bytes())
        data.extend(f"\r\n--{boundary}--\r\n".encode())
        req = urllib.request.Request(self.base + path, data=data, headers={"Content-Type": f"multipart/form-data; boundary={boundary}"})
        with self.client.open(req, timeout=20) as r:
            return r.read()


def cli(cwd, env, *args):
    p = subprocess.run(["java", "-jar", str(BATCH), *map(str, args)], cwd=cwd, env=env, capture_output=True, text=True, timeout=60)
    if p.returncode:
        raise AssertionError(f"CLI exited {p.returncode}: {p.stdout}\n{p.stderr}")
    return p.stdout


def run():
    with tempfile.TemporaryDirectory(prefix="mig-distribution-") as tmp:
        root = pathlib.Path(tmp)
        env = {**os.environ, "MIGBOARD_ADMIN_PASSWORD": secrets.token_urlsafe(16),
               "MIGBOARD_BUSINESS_PASSWORD": secrets.token_urlsafe(16), "MIGBOARD_DEMO_SEED": "false", "MIGBOARD_CATALOG_ALLOW_LAB": "true"}
        cli(root, env, "keygen", root/"web-keys")
        cli(root, env, "keygen", root/"batch-keys")
        env.update(MIGBOARD_APPROVAL_PRIVATE_KEY=str(root/"web-keys/approval-private.key"),
                   MIGBOARD_EVIDENCE_PUBLIC_KEY=str(root/"batch-keys/approval-public.key"),
                   MIG_BATCH_EVIDENCE_PRIVATE_KEY=str(root/"batch-keys/approval-private.key"))
        with socket.socket() as s:
            s.bind(("127.0.0.1", 0))
            port = s.getsockname()[1]
        env["MIGBOARD_PORT"] = str(port)
        base = f"http://127.0.0.1:{port}"
        with (root/"web.log").open("wb") as log:
            server = subprocess.Popen(["java", "-jar", str(WEB)], cwd=root, env=env, stdout=log, stderr=subprocess.STDOUT)
            try:
                anonymous = urllib.request.build_opener(urllib.request.ProxyHandler({}))
                for _ in range(100):
                    if server.poll() is not None:
                        raise AssertionError("web exited during startup")
                    try:
                        with anonymous.open(base+"/login", timeout=1) as r:
                            if r.status == 200:
                                break
                    except OSError:
                        time.sleep(.25)
                else:
                    raise AssertionError("web startup timeout")
                business=BrowserSession(base, "business", env["MIGBOARD_BUSINESS_PASSWORD"])
                admin=BrowserSession(base, "admin", env["MIGBOARD_ADMIN_PASSWORD"])
                for file in sorted((ROOT/"examples/catalog").glob("*.json")):
                    page,_=admin.get("/catalog")
                    page=admin.upload("/catalog/import",page,{},file)
                    assert "메타 스냅샷 등록 완료".encode() in page
                approved_refs=[]
                set_env={**env,"MIG_BATCH_CHUNK":"2"}
                for name, track, source_profile, rows in [
                    ("02_oracle_to_tibero_TB_SALES.md","oracle-tibero","ORACLE_OLD",3),
                    ("01_tibero_to_tibero_SALES_HIST.md","tibero-tibero","TIBERO_OLD",2),
                    ("03_oracle_to_tibero_COLUMN_TRANSFORM.md","column-transform","ORACLE_CONTACT",3),
                ]:
                    target_profile={"oracle-tibero":"TIBERO_NEW_OT","tibero-tibero":"TIBERO_NEW_TT","column-transform":"TIBERO_CONTACT"}[track]
                    md=(ROOT/"examples"/name).read_text(encoding="utf-8").replace("profile: TIBERO_NEW",f"profile: {target_profile}")
                    page,_=business.get("/contracts")
                    page,url=business.post("/contracts",{"markdown":md},page)
                    doc=urllib.parse.parse_qs(urllib.parse.urlparse(url).query)["id"][0]
                    assert b"CODE_MAP" in page if track=="oracle-tibero" else b"COPY" in page
                    version=1
                    if track=="column-transform":
                        assert b"AUTO_COPY" in page and b"CONCAT" in page and b"SPLIT" in page
                        # Exercise the advanced mapping editor, not just the raw full-document editor.
                        class MappingText(html.parser.HTMLParser):
                            def __init__(self, html_text):
                                super().__init__(); self.value=""; self.active=False; self.feed(html_text)
                            def handle_starttag(self, tag, attrs):
                                if tag=="textarea" and dict(attrs).get("name")=="mapping": self.active=True
                            def handle_endtag(self, tag):
                                if tag=="textarea": self.active=False
                            def handle_data(self, data):
                                if self.active: self.value+=data
                        mapping=MappingText(page.decode()).value
                        assert "AUTO_COPY" in mapping
                        page,_=business.post(f"/contracts/{doc}/mapping",{"version":"1","mapping":mapping},page)
                        assert b"AUTO_COPY" in page and b"SPLIT" in page
                        version=2
                    page,_=business.post(f"/contracts/{doc}/transition",{"version":str(version),"action":"submit"},page)
                    page,_=admin.get("/contracts?id="+doc)
                    page,_=admin.post(f"/contracts/{doc}/transition",{"version":str(version+1),"action":"approve","note":"synthetic fixture"},page)
                    bundle,_=admin.get(f"/contracts/{doc}/versions/{version+2}/bundle")
                    approved=root/(track+".json")
                    approved.write_bytes(bundle)
                    review,_=admin.get(f"/contracts/{doc}/versions/{version+2}/review")
                    assert b"SHA-256" in review
                    exported,_=business.get(f"/contracts/{doc}/versions/{version+2}/approved-md")
                    assert b"status: APPROVED" in exported and b"original_md_sha256:" in exported
                    ddl,_=business.get(f"/contracts/{doc}/versions/{version+2}/target-ddl")
                    assert b"CREATE TABLE " in ddl and b"PRIMARY KEY" in ddl and b"SHA-256:" in ddl
                    assert b"asis_catalog_snapshot:" in exported
                    cli_ddl=root/(track+"-target.sql")
                    cli(root,env,"ddl",approved,root/"web-keys/approval-public.key",cli_ddl)
                    assert b"CREATE TABLE " in cli_ddl.read_bytes() and b"PRIMARY KEY" in cli_ddl.read_bytes()
                    # Web SQL contains the server catalog pin header, CLI SQL only the signed MD identity.
                    assert ddl.endswith(cli_ddl.read_bytes())
                    if track=="column-transform": assert b"RESOLVED_AUTO_1" in exported and b"default: EXPLICIT" in exported
                    lab=root/track
                    cli(root,env,"lab-init",lab,track)
                    local={**env,"MIG_BATCH_CHUNK":"2"}
                    for profile, suffix in [(source_profile,"source"),(target_profile,"target")]:
                        local.update({f"MIG_{profile}_URL":f"jdbc:h2:file:{lab/suffix};MODE=Oracle",
                                      f"MIG_{profile}_USER":"sa", f"MIG_{profile}_PASSWORD":"mig-lab-only"})
                    work=lab/"work"; pub=root/"web-keys/approval-public.key"
                    cli(root,local,"check",approved,pub,work,"--lab")
                    cli(root,local,"run",approved,pub,work,"--lab","--confirm-frozen")
                    cli(root,local,"verify",approved,pub,work,"--lab")
                    reports=[json.loads(p.read_text()) for p in work.glob("report-*.json")]
                    done=next(r for r in reports if r["status"]=="COMPLETED")
                    assert done["sourceRows"]==done["targetRows"]==done["identicalRows"]==rows
                    assert done["lab"] is True and done["documentId"]==doc and done["version"]==version+2
                    page,_=admin.get(f"/contracts?id={doc}&version={version+2}")
                    page=admin.upload("/contracts/evidence",page,{"id":doc,"version":str(version+2)},work/f"evidence-{done['attempt']}.json")
                    assert b"COMPLETED" in page and "서명된 배치 증적 등록 완료".encode() in page
                    print(f"{track}: packaged web approval, signed bundle, {rows} rows, batch check/run/verify and signed evidence import PASS",flush=True)
                    approved_refs.append(f"{doc}:{version+2}")
                    new_lab=root/("set-"+track)
                    cli(root,env,"lab-init",new_lab,track)
                    for profile,suffix in [(source_profile,"source"),(target_profile,"target")]:
                        set_env.update({f"MIG_{profile}_URL":f"jdbc:h2:file:{new_lab/suffix};MODE=Oracle",
                                        f"MIG_{profile}_USER":"sa",f"MIG_{profile}_PASSWORD":"mig-lab-only"})
                page,_=admin.get("/contracts/plans")
                page,url=admin.post("/contracts/plans",{"name":"테스트 이관 세트","members":"\n".join(approved_refs)},page)
                plan_id=urllib.parse.parse_qs(urllib.parse.urlparse(url).query)["id"][0]
                signed_set,_=admin.get(f"/contracts/plans/{plan_id}/bundle")
                set_file=root/"cutover.json";set_file.write_bytes(signed_set)
                work=root/"cutover-work"
                cli(root,set_env,"check-set",set_file,pub,work,"--lab")
                cli(root,set_env,"run-set",set_file,pub,work,"--lab","--confirm-frozen")
                cli(root,set_env,"verify-set",set_file,pub,work,"--lab")
                state=json.loads((work/"cutover.state.json").read_text())
                assert state["status"]=="COMPLETED" and len(state["baselines"])==3
                print("ordered frozen three-table cutover set: packaged check-set/run-set/verify-set PASS",flush=True)
            finally:
                server.terminate()
                try:
                    server.wait(timeout=10)
                except subprocess.TimeoutExpired:
                    server.kill(); server.wait()


if __name__=="__main__":
    run()
