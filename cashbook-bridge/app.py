#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
Cashbook 手机端桥接服务（零第三方依赖，仅标准库）

作用：
  - 把 Cashbook(9090) 的内部接口封装成手机 App 好用的接口
  - 增加 /api/summary /api/calendar /api/stats 这类聚合接口，减少 App 端计算
  - App 用 Cashbook 自己的账号密码登录，桥接服务不保存任何密码，只做透传

鉴权：App 登录后拿到 Cashbook 的 JWT，后续请求带 Authorization: <jwt>，
桥接服务原样转给 Cashbook，由 Cashbook 校验。

环境变量：
  CB_URL    Cashbook 地址，默认 http://192.168.31.173:9090
  PORT      监听端口，默认 8092
"""

import json
import os
import time as _time
import urllib.error
import urllib.parse
import urllib.request
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer


def _time_str(fmt="%Y-%m-%d %H:%M:%S", ts=None):
    return _time.strftime(fmt, _time.localtime(ts)) if ts else _time.strftime(fmt)

CB_URL = (os.environ.get("CB_URL") or "http://192.168.31.173:9090").rstrip("/")
PORT = int(os.environ.get("PORT") or 8092)
TIMEOUT = 25

# App 自更新：安装包与 latest.json 放这个目录（容器内挂载）
RELEASES_DIR = os.environ.get("RELEASES_DIR") or "/app/releases"
# 生成下载地址用的外部前缀，留空则按请求头 Host 拼
PUBLIC_BASE = (os.environ.get("PUBLIC_BASE") or "").rstrip("/")
# 每次备份都会在服务器留一份，保留最近这么多份
BACKUP_DIR = os.environ.get("BACKUP_DIR") or os.path.join(RELEASES_DIR, "backups")
KEEP_BACKUPS = int(os.environ.get("KEEP_BACKUPS") or 6)

FLOW_FIELDS = ("id", "day", "flowType", "industryType", "payType", "name", "money", "description", "invoice", "attribution")


ERROR_TEXT = {
    400: "NO Permissions",
    401: "NO Permissions",
    403: "NO Permissions",
    404: "接口不存在",
}


def ok(data=None):
    return {"c": 200, "m": "", "d": data}


def err(msg, data=None):
    return {"c": 500, "m": str(msg), "d": data}


class UpstreamError(Exception):
    def __init__(self, status, body):
        super().__init__("upstream %s" % status)
        self.status = status
        self.body = body


def call_cashbook(path, method="GET", body=None, raw=None, content_type=None, token=None):
    """调用 Cashbook 接口，返回解析后的 JSON（含 c/m/d）"""
    url = CB_URL + path
    data = None
    headers = {"Accept": "application/json"}
    if token:
        headers["Authorization"] = token
    if raw is not None:
        data = raw
        headers["Content-Type"] = content_type or "application/octet-stream"
    elif body is not None:
        data = json.dumps(body, ensure_ascii=False).encode("utf-8")
        headers["Content-Type"] = "application/json"
    req = urllib.request.Request(url, data=data, headers=headers, method=method)
    try:
        with urllib.request.urlopen(req, timeout=TIMEOUT) as resp:
            text = resp.read().decode("utf-8", "replace")
    except urllib.error.HTTPError as e:
        text = e.read().decode("utf-8", "replace")
        raise UpstreamError(e.code, text)
    except Exception as e:  # 网络错误
        raise UpstreamError(502, str(e))
    try:
        return json.loads(text)
    except Exception:
        raise UpstreamError(502, text[:200])


def unwrap(resp, what="请求"):
    """Cashbook 返回 c=200 才算成功，否则抛错"""
    if not isinstance(resp, dict):
        raise UpstreamError(502, "返回格式异常")
    if resp.get("c") != 200:
        raise UpstreamError(resp.get("c") or 500, resp.get("m") or (what + "失败"))
    return resp.get("d")


def num(v):
    try:
        return float(v or 0)
    except Exception:
        return 0.0


def flow_sig(f):
    """判断“同一笔”用的指纹：日期+收支+金额+名称+分类+支付方式"""
    return (
        str(f.get("day") or ""),
        str(f.get("flowType") or ""),
        round(num(f.get("money")), 2),
        str(f.get("name") or ""),
        str(f.get("industryType") or ""),
        str(f.get("payType") or ""),
    )


def fetch_invoice_bytes(name, token):
    """通过上游接口把小票图片读成字节"""
    url = CB_URL + "/api/entry/flow/invoice/show?invoice=" + urllib.parse.quote(str(name))
    req = urllib.request.Request(url, headers={"Authorization": token})
    try:
        with urllib.request.urlopen(req, timeout=TIMEOUT) as resp:
            return resp.read(), (resp.headers.get("Content-Type") or "image/jpeg")
    except Exception:
        raise UpstreamError(404, "读不到小票 " + str(name))


def build_multipart(fields, files):
    """拼 multipart/form-data：fields=dict，files=[(字段名, 文件名, mime, bytes)]"""
    import uuid

    boundary = "----cashbook" + uuid.uuid4().hex
    chunks = []
    for k, v in fields.items():
        chunks.append(
            ('--%s\r\nContent-Disposition: form-data; name="%s"\r\n\r\n%s\r\n' % (boundary, k, v)).encode("utf-8")
        )
    for field, filename, mime, data in files:
        chunks.append(
            (
                '--%s\r\nContent-Disposition: form-data; name="%s"; filename="%s"\r\nContent-Type: %s\r\n\r\n'
                % (boundary, field, filename, mime)
            ).encode("utf-8")
        )
        chunks.append(data)
        chunks.append(b"\r\n")
    chunks.append(("--%s--\r\n" % boundary).encode("utf-8"))
    return b"".join(chunks), "multipart/form-data; boundary=%s" % boundary


def money(v):
    return round(num(v), 2)


def month_range(month):
    """month=YYYY-MM -> (startDay, endDay)"""
    import calendar

    y, m = [int(x) for x in month.split("-")[:2]]
    last = calendar.monthrange(y, m)[1]
    return "%04d-%02d-01" % (y, m), "%04d-%02d-%02d" % (y, m, last)


def page_flows(book_id, start_day=None, end_day=None, page_size=-1, page_num=1, token=None):
    body = {"bookId": book_id, "pageNum": page_num, "pageSize": page_size}
    if start_day:
        body["startDay"] = start_day
    if end_day:
        body["endDay"] = end_day
    d = unwrap(call_cashbook("/api/entry/flow/page", "POST", body, token=token), "查询流水")
    return d or {}


def aggregate(flows):
    """按日/分类/支付方式聚合（跳过已平账的）"""
    days = {}
    industry = {}
    pay = {}
    total_in = 0.0
    total_out = 0.0
    total_zero = 0.0
    for f in flows:
        if f.get("eliminate") == 1:
            continue
        m = money(f.get("money"))
        t = f.get("flowType") or ""
        day = f.get("day") or ""
        if day:
            g = days.setdefault(day, {"day": day, "inSum": 0.0, "outSum": 0.0, "zeroSum": 0.0})
            if t == "收入":
                g["inSum"] += m
            elif t == "支出":
                g["outSum"] += m
            else:
                g["zeroSum"] += m
        if t == "收入":
            total_in += m
            key = f.get("industryType") or "未分类"
            industry[key] = industry.get(key, 0.0) + m
        elif t == "支出":
            total_out += m
            key = f.get("industryType") or "未分类"
            industry[key] = industry.get(key, 0.0) + m
        else:
            total_zero += m
        pk = f.get("payType") or "未填写"
        pay[pk] = pay.get(pk, 0.0) + m
    for g in days.values():
        for k in ("inSum", "outSum", "zeroSum"):
            g[k] = round(g[k], 2)
    return {
        "inSum": round(total_in, 2),
        "outSum": round(total_out, 2),
        "zeroSum": round(total_zero, 2),
        "balance": round(total_in - total_out, 2),
        "days": sorted(days.values(), key=lambda x: x["day"]),
        "industry": [{"name": k, "sum": round(v, 2)} for k, v in sorted(industry.items(), key=lambda x: -x[1])],
        "payType": [{"name": k, "sum": round(v, 2)} for k, v in sorted(pay.items(), key=lambda x: -x[1])],
    }


class Handler(BaseHTTPRequestHandler):
    server_version = "CashbookBridge/1.3.0"

    # ---------- 基础工具 ----------
    def log_message(self, fmt, *args):
        print("%s - %s" % (self.address_string(), fmt % args), flush=True)

    def send_json(self, obj, status=200):
        raw = json.dumps(obj, ensure_ascii=False).encode("utf-8")
        self.send_response(status)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(raw)))
        self.send_header("Access-Control-Allow-Origin", "*")
        self.end_headers()
        self.wfile.write(raw)

    def read_raw(self):
        try:
            length = int(self.headers.get("Content-Length") or 0)
        except Exception:
            length = 0
        return self.rfile.read(length) if length > 0 else b""

    def read_json(self):
        raw = self.read_raw()
        if not raw:
            return {}
        try:
            return json.loads(raw.decode("utf-8"))
        except Exception:
            return {}

    @property
    def token(self):
        return self.headers.get("Authorization") or ""

    def query(self):
        parsed = urllib.parse.urlparse(self.path)
        return parsed.path, urllib.parse.parse_qs(parsed.query or "")

    def need(self, params, *names):
        for n in names:
            if not params.get(n):
                raise UpstreamError(400, "缺少参数 " + n)
        return [params.get(n)[0] for n in names]

    # ---------- 路由 ----------
    def do_OPTIONS(self):
        self.send_response(204)
        self.send_header("Access-Control-Allow-Origin", "*")
        self.send_header("Access-Control-Allow-Headers", "Authorization,Content-Type")
        self.send_header("Access-Control-Allow-Methods", "GET,POST,OPTIONS")
        self.end_headers()

    def do_GET(self):
        path, q = self.query()
        try:
            if path == "/api/ping":
                return self.send_json(ok({"bridge": "cashbook-bridge", "version": "1.3.0", "cashbook": CB_URL}))
            if path == "/api/health":
                return self.send_json(ok({"status": "up"}))
            if path == "/api/app/version":
                return self.send_json(ok(self.app_version()))
            if path.startswith("/apk/"):
                return self.serve_apk(path[len("/apk/"):])
            token = self.require_token()
            if path == "/api/books":
                d = unwrap(call_cashbook("/api/entry/book/all", "GET", token=token), "获取账本")
                return self.send_json(ok(d))
            if path == "/api/types":
                return self.send_json(ok(self.types(q, token)))
            if path == "/api/summary":
                return self.send_json(ok(self.summary(q, token)))
            if path == "/api/calendar":
                return self.send_json(ok(self.calendar(q, token)))
            if path == "/api/stats":
                return self.send_json(ok(self.stats(q, token)))
            if path == "/api/flows":
                book, start, end = self.need(q, "bookId", "startDay", "endDay")
                d = page_flows(book, start, end, page_size=-1, token=token)
                return self.send_json(ok(d))
            if path == "/api/flows/invoice/show":
                name = q.get("invoice", [""])[0]
                if not name:
                    raise UpstreamError(400, "缺少参数 invoice")
                return self.proxy_image(name, token)
            if path == "/api/backup":
                return self.make_backup(q, token)
            if path == "/api/backups":
                return self.send_json(ok(self.list_backups()))
            if path.startswith("/api/backups/"):
                return self.serve_backup(path[len("/api/backups/"):])
            return self.send_json(err("接口不存在"), 404)
        except UpstreamError as e:
            return self.send_json(self.map_error(e), 200 if isinstance(e.status, int) and e.status == 200 else 200)
        except Exception as e:
            return self.send_json(err("桥接服务异常: %s" % e))

    def do_POST(self):
        path, q = self.query()
        try:
            if path == "/api/login":
                body = self.read_json()
                resp = call_cashbook("/api/login", "POST", body)
                if resp.get("c") != 200:
                    return self.send_json(err(resp.get("m") or "登录失败"))
                return self.send_json(resp)
            if path == "/api/ping":
                return self.send_json(ok({"bridge": "cashbook-bridge"}))
            token = self.require_token()
            if path == "/api/books/add":
                body = self.read_json()
                d = unwrap(call_cashbook("/api/entry/book/add", "POST", body, token=token), "新增账本")
                return self.send_json(ok(d))
            if path == "/api/flows":
                body = self.read_json()
                d = unwrap(call_cashbook("/api/entry/flow/add", "POST", body, token=token), "记账失败")
                return self.send_json(ok(d))
            if path == "/api/flows/update":
                body = self.read_json()
                d = unwrap(call_cashbook("/api/entry/flow/update", "POST", body, token=token), "修改失败")
                return self.send_json(ok(d))
            if path == "/api/flows/delete":
                body = self.read_json()
                d = unwrap(call_cashbook("/api/entry/flow/del", "POST", body, token=token), "删除失败")
                return self.send_json(ok(d))
            if path == "/api/flows/page":
                body = self.read_json()
                d = unwrap(call_cashbook("/api/entry/flow/page", "POST", body, token=token), "查询流水")
                return self.send_json(ok(d))
            if path == "/api/flows/invoice":
                raw = self.read_raw()
                ctype = self.headers.get("Content-Type") or ""
                d = unwrap(
                    call_cashbook(
                        "/api/entry/flow/invoice/upload",
                        "POST",
                        raw=raw,
                        content_type=ctype,
                        token=token,
                    ),
                    "小票上传失败",
                )
                return self.send_json(ok(d))
            if path == "/api/flows/invoice/delete":
                body = self.read_json()
                d = unwrap(call_cashbook("/api/entry/flow/invoice/del", "POST", body, token=token), "删除小票失败")
                return self.send_json(ok(d))
            if path == "/api/types/update":
                body = self.read_json()
                d = unwrap(call_cashbook("/api/entry/flow/type/update", "POST", body, token=token), "更新分类失败")
                return self.send_json(ok(d))
            if path == "/api/merge/auto":
                body = self.read_json()
                d = unwrap(call_cashbook("/api/entry/flow/condidate/autos", "POST", body, token=token), "平账候选失败")
                return self.send_json(ok(d))
            if path == "/api/merge/confirm":
                body = self.read_json()
                d = unwrap(call_cashbook("/api/entry/flow/condidate/confirm", "POST", body, token=token), "平账失败")
                return self.send_json(ok(d))
            if path == "/api/restore":
                return self.send_json(ok(self.restore(q, token)))
            return self.send_json(err("接口不存在"), 404)
        except UpstreamError as e:
            return self.send_json(self.map_error(e))
        except Exception as e:
            return self.send_json(err("桥接服务异常: %s" % e))

    def require_token(self):
        t = self.token
        if not t:
            raise UpstreamError(400, "请先登录")
        return t

    # ---------- 小票图片代理 ----------
    def proxy_image(self, name, token):
        import urllib.parse as _up

        url = CB_URL + "/api/entry/flow/invoice/show?invoice=" + _up.quote(str(name))
        req = urllib.request.Request(url, headers={"Authorization": token})
        try:
            with urllib.request.urlopen(req, timeout=TIMEOUT) as resp:
                data = resp.read()
                ctype = resp.headers.get("Content-Type") or "image/jpeg"
        except Exception:
            raise UpstreamError(404, "读不到这张小票")
        self.send_response(200)
        self.send_header("Content-Type", ctype)
        self.send_header("Content-Length", str(len(data)))
        self.send_header("Cache-Control", "max-age=600")
        self.end_headers()
        try:
            self.wfile.write(data)
        except Exception:
            pass

    # ---------- App 自更新 ----------
    def app_version(self):
        meta = os.path.join(RELEASES_DIR, "latest.json")
        if not os.path.isfile(meta):
            raise UpstreamError(404, "还没有发布任何版本")
        with open(meta, "r", encoding="utf-8") as fh:
            info = json.load(fh)
        if info.get("file"):
            base = PUBLIC_BASE or ("http://" + (self.headers.get("Host") or "localhost"))
            info["url"] = base + "/apk/" + str(info["file"])
            fp = os.path.join(RELEASES_DIR, str(info["file"]))
            if os.path.isfile(fp):
                info["size"] = os.path.getsize(fp)
                if not info.get("md5"):
                    import hashlib

                    h = hashlib.md5()
                    with open(fp, "rb") as f2:
                        for chunk in iter(lambda: f2.read(1024 * 256), b""):
                            h.update(chunk)
                    info["md5"] = h.hexdigest()
        return info

    def serve_apk(self, name):
        import posixpath

        name = posixpath.basename(urllib.parse.unquote(name))
        fp = os.path.join(RELEASES_DIR, name)
        if not name or not os.path.isfile(fp):
            return self.send_json(err("安装包不存在"), 404)
        size = os.path.getsize(fp)
        self.send_response(200)
        self.send_header("Content-Type", "application/vnd.android.package-archive")
        self.send_header("Content-Length", str(size))
        self.send_header("Content-Disposition", "attachment; filename=%s" % name)
        self.send_header("Accept-Ranges", "none")
        self.end_headers()
        with open(fp, "rb") as fh:
            while True:
                chunk = fh.read(1024 * 64)
                if not chunk:
                    break
                try:
                    self.wfile.write(chunk)
                except Exception:
                    break

    def map_error(self, e):
        msg = ERROR_TEXT.get(e.status, e.body if isinstance(e.body, str) else "请求失败")
        if isinstance(e.body, str) and e.body and e.status not in ERROR_TEXT:
            msg = e.body[:200]
        return err(msg)

    # ---------- 备份 / 恢复 ----------
    def send_blob(self, blob, ctype, filename=None):
        self.send_response(200)
        self.send_header("Content-Type", ctype)
        self.send_header("Content-Length", str(len(blob)))
        if filename:
            self.send_header("Content-Disposition", "attachment; filename=%s" % filename)
        self.end_headers()
        try:
            self.wfile.write(blob)
        except Exception:
            pass

    def save_backup_copy(self, filename, blob):
        """服务器上也留一份（手机上丢了还能从 NAS 取）"""
        try:
            os.makedirs(BACKUP_DIR, exist_ok=True)
            fp = os.path.join(BACKUP_DIR, filename)
            with open(fp, "wb") as fh:
                fh.write(blob)
            files = sorted(
                (os.path.join(BACKUP_DIR, n) for n in os.listdir(BACKUP_DIR) if n.endswith(".zip")),
                key=lambda x: os.path.getmtime(x),
                reverse=True,
            )
            for old in files[KEEP_BACKUPS:]:
                try:
                    os.remove(old)
                except Exception:
                    pass
        except Exception as e:
            print("save backup copy failed: %s" % e, flush=True)

    def list_backups(self):
        items = []
        try:
            if os.path.isdir(BACKUP_DIR):
                for n in os.listdir(BACKUP_DIR):
                    if not n.endswith(".zip"):
                        continue
                    fp = os.path.join(BACKUP_DIR, n)
                    items.append(
                        {
                            "file": n,
                            "size": os.path.getsize(fp),
                            "createdAt": _time_str(ts=os.path.getmtime(fp)),
                        }
                    )
        except Exception:
            pass
        items.sort(key=lambda x: x["createdAt"], reverse=True)
        return {"dir": BACKUP_DIR, "items": items}

    def serve_backup(self, name):
        import posixpath

        name = posixpath.basename(urllib.parse.unquote(name))
        fp = os.path.join(BACKUP_DIR, name)
        if not name or not os.path.isfile(fp):
            return self.send_json(err("备份文件不存在"), 404)
        with open(fp, "rb") as fh:
            blob = fh.read()
        self.send_blob(blob, "application/zip", name)

    def make_backup(self, q, token):
        import io
        import zipfile

        scope = (q.get("bookId", [""])[0] or "all").strip()
        with_invoice = q.get("withInvoice", ["1"])[0] != "0"
        books = unwrap(call_cashbook("/api/entry/book/all", "GET", token=token), "获取账本") or []
        if scope and scope != "all":
            books = [b for b in books if str(b.get("bookId") or b.get("id")) == scope]
        if not books:
            raise UpstreamError(404, "没有可备份的账本")

        data = {
            "app": "cashbook-bridge",
            "format": "cashbook-backup",
            "version": 1,
            "createdAt": _time_str(),
            "books": [],
            "flows": [],
        }
        invoice_files = {}
        missing_invoices = 0
        for b in books:
            bid = str(b.get("bookId") or b.get("id"))
            data["books"].append(
                {
                    k: b.get(k)
                    for k in ("id", "bookId", "bookName", "budget", "description", "share", "userId")
                    if k in b
                }
            )
            rows = page_flows(bid, None, None, page_size=-1, token=token).get("data") or []
            for f in rows:
                row = {k: f.get(k) for k in FLOW_FIELDS}
                row["bookId"] = bid
                refs = []
                raw_inv = str(row.get("invoice") or "")
                for name in [x.strip() for x in raw_inv.split(",") if x.strip()]:
                    arc = "invoices/" + name
                    if with_invoice and arc not in invoice_files:
                        try:
                            blob, _ctype = fetch_invoice_bytes(name, token)
                            invoice_files[arc] = blob
                            refs.append(arc)
                        except UpstreamError:
                            missing_invoices += 1
                    elif arc in invoice_files:
                        refs.append(arc)
                row["invoices"] = refs
                data["flows"].append(row)

        data["counts"] = {
            "books": len(data["books"]),
            "flows": len(data["flows"]),
            "invoices": len(invoice_files),
            "missingInvoices": missing_invoices,
        }
        buf = io.BytesIO()
        with zipfile.ZipFile(buf, "w", zipfile.ZIP_DEFLATED) as zf:
            zf.writestr("backup.json", json.dumps(data, ensure_ascii=False))
            for arc, blob in invoice_files.items():
                zf.writestr(arc, blob)
        blob = buf.getvalue()

        filename = "cashbook-backup-%s.zip" % _time_str("%Y%m%d-%H%M%S")
        self.save_backup_copy(filename, blob)
        print(
            "backup %s: books=%d flows=%d invoices=%d missing=%d size=%d"
            % (
                filename,
                len(data["books"]),
                len(data["flows"]),
                len(invoice_files),
                missing_invoices,
                len(blob),
            ),
            flush=True,
        )
        self.send_blob(blob, "application/zip", filename)

    def upload_invoices(self, book_id, flow_id, files, token):
        ts = int(_time.time() * 1000)
        parts = []
        for i, (nm, raw) in enumerate(files, 1):
            ext = os.path.splitext(nm)[1] or ".jpg"
            fname = "%s-%s-%d-%d%s" % (book_id, flow_id, ts + i, i, ext)
            mime = "image/png" if ext.lower() == ".png" else "image/jpeg"
            parts.append(("invoice", fname, mime, raw))
        body, ctype = build_multipart({"bookId": book_id, "id": str(flow_id)}, parts)
        unwrap(
            call_cashbook("/api/entry/flow/invoice/upload", "POST", raw=body, content_type=ctype, token=token),
            "小票上传失败",
        )

    def restore(self, q, token):
        import io
        import zipfile

        book_id = (q.get("bookId", [""])[0] or "").strip()
        if not book_id:
            raise UpstreamError(400, "缺少参数 bookId（恢复到哪个账本）")
        skip_dup = q.get("skipDuplicate", ["1"])[0] != "0"
        blob = self.read_raw()
        if not blob:
            raise UpstreamError(400, "没有收到备份文件")

        invoices = {}
        if blob[:2] == b"PK":
            try:
                with zipfile.ZipFile(io.BytesIO(blob)) as zf:
                    names = zf.namelist()
                    if "backup.json" not in names:
                        raise UpstreamError(400, "备份包缺少 backup.json")
                    data = json.loads(zf.read("backup.json").decode("utf-8"))
                    for n in names:
                        if n.startswith("invoices/"):
                            invoices[n] = zf.read(n)
            except UpstreamError:
                raise
            except Exception as e:
                raise UpstreamError(400, "备份包损坏：%s" % e)
        else:
            try:
                data = json.loads(blob.decode("utf-8"))
            except Exception:
                raise UpstreamError(400, "备份文件格式不正确（既不是 zip 也不是 json）")

        if data.get("format") not in (None, "cashbook-backup"):
            raise UpstreamError(400, "不是记账本备份文件")
        rows = data.get("flows") or []
        if not rows:
            raise UpstreamError(400, "备份里没有流水")

        existing = set()
        if skip_dup:
            for f in page_flows(book_id, None, None, page_size=-1, token=token).get("data") or []:
                existing.add(flow_sig(f))

        added = skipped = failed = inv_ok = 0
        errors = []
        for f in rows:
            s = flow_sig(f)
            if skip_dup and s in existing:
                skipped += 1
                continue
            body = {
                "bookId": book_id,
                "day": str(f.get("day") or ""),
                "flowType": str(f.get("flowType") or ""),
                "industryType": str(f.get("industryType") or ""),
                "payType": str(f.get("payType") or ""),
                "name": str(f.get("name") or ""),
                "money": num(f.get("money")),
                "description": str(f.get("description") or ""),
                "attribution": str(f.get("attribution") or ""),
            }
            if not body["day"]:
                failed += 1
                if len(errors) < 10:
                    errors.append("跳过一条没有日期的记录")
                continue
            try:
                created = unwrap(call_cashbook("/api/entry/flow/add", "POST", body, token=token), "记账失败")
            except UpstreamError as e:
                failed += 1
                if len(errors) < 10:
                    errors.append("%s %s: %s" % (body["day"], body["name"] or body["money"], e.body))
                continue
            added += 1
            flow_id = (created or {}).get("id")
            files = [(ref.split("/")[-1], invoices[ref]) for ref in (f.get("invoices") or []) if ref in invoices]
            if files and flow_id:
                try:
                    self.upload_invoices(book_id, flow_id, files, token)
                    inv_ok += len(files)
                except UpstreamError as e:
                    if len(errors) < 10:
                        errors.append("小票上传失败：%s" % (e.body,))
        print(
            "restore -> %s: flows=%d added=%d skipped=%d failed=%d invoices=%d"
            % (book_id, len(rows), added, skipped, failed, inv_ok),
            flush=True,
        )
        return {
            "bookId": book_id,
            "flows": len(rows),
            "added": added,
            "skipped": skipped,
            "failed": failed,
            "invoices": inv_ok,
            "errors": errors,
        }

    # ---------- 业务聚合 ----------
    def types(self, q, token):
        book_id = q.get("bookId", [""])[0]
        if not book_id:
            raise UpstreamError(400, "缺少参数 bookId")
        # 上游 getAll 用 distinct(industryType) 取一行，flowType 是随机挑的一条，
        # 同一分类在“支出/收入”都用过时会只归到一个方向。所以按方向分别查一次再合并。
        buckets = {"支出": [], "收入": [], "不计收支": []}
        pays = []
        for flow_type in ("支出", "收入", "不计收支"):
            items = unwrap(
                call_cashbook(
                    "/api/entry/flow/type/getAll",
                    "POST",
                    {"bookId": book_id, "flowType": flow_type},
                    token=token,
                ),
                "获取分类",
            )
            for item in items or []:
                v = (item.get("value") or "").strip()
                if not v:
                    continue
                if item.get("type") == "支出类型/收入类型":
                    bucket = buckets[flow_type]
                    if v not in bucket:
                        bucket.append(v)
                elif v not in pays:
                    pays.append(v)
        for lst in (buckets["支出"], buckets["收入"], buckets["不计收支"], pays):
            lst.sort()
        return {
            "industry": {
                "支出": buckets["支出"],
                "收入": buckets["收入"],
                "不计收支": buckets["不计收支"],
            },
            "payTypes": pays,
        }

    def summary(self, q, token):
        book_id = q.get("bookId", [""])[0]
        day = q.get("day", [""])[0]
        if not book_id or not day:
            raise UpstreamError(400, "缺少参数 bookId / day")
        today = page_flows(book_id, day, day, page_size=-1, token=token)
        month_start, month_end = month_range(day[:7])
        month = page_flows(book_id, month_start, month_end, page_size=-1, token=token)
        recent = page_flows(book_id, None, None, page_size=8, token=token)
        agg_today = aggregate(today.get("data") or [])
        agg_month = aggregate(month.get("data") or [])
        return {
            "day": day,
            "today": {k: agg_today[k] for k in ("inSum", "outSum", "balance")},
            "month": {"month": day[:7], **{k: agg_month[k] for k in ("inSum", "outSum", "balance")}},
            "todayCount": len(today.get("data") or []),
            "recent": (recent.get("data") or [])[:8],
        }

    def calendar(self, q, token):
        book_id = q.get("bookId", [""])[0]
        month = q.get("month", [""])[0]
        if not book_id or not month:
            raise UpstreamError(400, "缺少参数 bookId / month")
        start, end = month_range(month)
        d = page_flows(book_id, start, end, page_size=-1, token=token)
        agg = aggregate(d.get("data") or [])
        return {"month": month, "days": agg["days"], "inSum": agg["inSum"], "outSum": agg["outSum"]}

    def stats(self, q, token):
        book_id = q.get("bookId", [""])[0]
        month = q.get("month", [""])[0]
        if not book_id or not month:
            raise UpstreamError(400, "缺少参数 bookId / month")
        start, end = month_range(month)
        d = page_flows(book_id, start, end, page_size=-1, token=token)
        agg = aggregate(d.get("data") or [])
        return {"month": month, **agg, "count": len(d.get("data") or [])}


def main():
    print("cashbook-bridge listening on 0.0.0.0:%d -> %s" % (PORT, CB_URL), flush=True)
    server = ThreadingHTTPServer(("0.0.0.0", PORT), Handler)
    server.serve_forever()


if __name__ == "__main__":
    main()
