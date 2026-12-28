#!/usr/bin/env python3
"""Deploy Nviime Walls backend via the Cloudflare connector CLI.
Reads OWNER_TOKEN from .owner-token.txt (never printed)."""
import json, pathlib, subprocess, sys

HERE = pathlib.Path(__file__).parent
DB_ID = "YOUR_D1_DATABASE_ID"
SCRIPT = "nviime-walls"


def execute(code):
    args = json.dumps({"code": code})
    r = subprocess.run(
        ["/opt/hatch/bin/cloudflare", "execute", "--arguments-json", args],
        capture_output=True, text=True, timeout=180,
    )
    if r.returncode != 0:
        print("CLI error:", r.stderr[-2000:], file=sys.stderr)
        raise SystemExit(1)
    out = json.loads(r.stdout)
    text = out["content"][0]["text"]
    return json.loads(text)


def main():
    token = (HERE / ".owner-token.txt").read_text().strip()
    worker = (HERE / "worker.js").read_text()

    # 1. KV namespace (create or reuse)
    kv = execute(
        """async () => {
          try {
            const k = await cloudflare.request({method:"POST",
              path:`/accounts/${accountId}/storage/kv/namespaces`,
              body:{title:"nviime-walls"}});
            return {id:k.result.id, created:true};
          } catch(e) {
            const l = await cloudflare.request({method:"GET",
              path:`/accounts/${accountId}/storage/kv/namespaces`});
            const f = (l.result||[]).find(x=>x.title==="nviime-walls");
            return f ? {id:f.id, created:false} : {error:String(e.message||e)};
          }
        }"""
    )
    print("KV:", kv)
    if "id" not in kv:
        raise SystemExit("KV namespace failed")

    # 2. D1 table
    sql = (
        "CREATE TABLE IF NOT EXISTS wallpapers (id TEXT PRIMARY KEY, "
        "title TEXT NOT NULL, r2_key TEXT NOT NULL, width INTEGER DEFAULT 0, "
        "height INTEGER DEFAULT 0, size INTEGER DEFAULT 0, "
        "status TEXT DEFAULT 'pending', created INTEGER NOT NULL)"
    )
    table = execute(
        "async () => { const q = await cloudflare.request({method:\"POST\","
        f"path:`/accounts/${{accountId}}/d1/database/{DB_ID}/query`,"
        f"body:{{sql:{json.dumps(sql)}}}}}); return {{success:q.success}}; }}"
    )
    print("D1 table:", table)

    # 3. Deploy worker with bindings
    deploy_code = (
        "async () => {"
        f"const code = {json.dumps(worker)};"
        "const metadata = {main_module:'worker.js', compatibility_date:'2026-01-01', bindings:["
        f"{{type:'kv_namespace', name:'WALLS', namespace_id:{json.dumps(kv['id'])}}},"
        f"{{type:'d1', name:'DB', id:{json.dumps(DB_ID)}}},"
        f"{{type:'secret_text', name:'OWNER_TOKEN', text:{json.dumps(token)}}}"
        "]};"
        "const form = new FormData();"
        "form.append('metadata', new Blob([JSON.stringify(metadata)], {type:'application/json'}));"
        "form.append('worker.js', new Blob([code], {type:'application/javascript+module'}), 'worker.js');"
        f"const r = await cloudflare.request({{method:'PUT', path:`/accounts/${{accountId}}/workers/scripts/{SCRIPT}`, body:form}});"
        "return {success:r.success, id:r.result?.id}; }"
    )
    print("Deploy:", execute(deploy_code))

    # 4. Enable workers.dev subdomain for the script + read account subdomain
    sub = execute(
        "async () => {"
        f"const e = await cloudflare.request({{method:'POST', path:`/accounts/${{accountId}}/workers/scripts/{SCRIPT}/subdomain`, body:{{enabled:true}}}});"
        "const s = await cloudflare.request({method:'GET', path:`/accounts/${accountId}/workers/subdomain`});"
        "return {enabled:e.result?.enabled, subdomain:s.result?.subdomain}; }"
    )
    print("Subdomain:", sub)
    if sub.get("subdomain"):
        url = f"https://{SCRIPT}.{sub['subdomain']}.workers.dev"
        (HERE / "backend-url.txt").write_text(url + "\n")
        print("BACKEND_URL:", url)


if __name__ == "__main__":
    main()
