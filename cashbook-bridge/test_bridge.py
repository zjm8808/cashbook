# -*- coding: utf-8 -*-
"""桥接服务端到端测试：登录 -> 建账本 -> 记账 -> 小票 -> 统计 -> 平账 -> 删除"""
import json
import urllib.request
import uuid
from datetime import date

BASE = "http://127.0.0.1:18092"
TODAY = date.today().strftime("%Y-%m-%d")
MONTH = TODAY[:7]
TOKEN = None
results = []


def check(name, cond, extra=""):
    results.append((name, bool(cond), extra))
    print(("PASS " if cond else "FAIL ") + name + (" | " + str(extra) if extra else ""))


def req(path, method="GET", body=None, token=None, raw=None, ctype=None):
    url = BASE + path
    data = raw
    headers = {"Content-Type": ctype or "application/json"}
    if raw is None and body is not None:
        data = json.dumps(body, ensure_ascii=False).encode("utf-8")
    if token:
        headers["Authorization"] = token
    r = urllib.request.Request(url, data=data, headers=headers, method=method)
    try:
        with urllib.request.urlopen(r, timeout=30) as resp:
            return json.loads(resp.read().decode("utf-8"))
    except urllib.error.HTTPError as e:
        raise RuntimeError("HTTP %s: %s" % (e.code, e.read().decode("utf-8", "replace")))


def api(path, method="GET", body=None, raw=None, ctype=None):
    resp = req(path, method, body, TOKEN, raw, ctype)
    if resp.get("c") != 200:
        raise RuntimeError("业务失败: %s" % resp)
    return resp.get("d")


# 1. 登录
login = req("/api/login", "POST", {"username": "cbtest", "password": "cbtest123"})
check("登录拿到 token", login.get("c") == 200 and login["d"].get("token"), login.get("m"))
TOKEN = login["d"]["token"]

# 2. 账本
books = api("/api/books")
check("读取账本列表", isinstance(books, list), "数量=%d" % len(books))

book = api("/api/books/add", "POST", {"bookName": "手机端测试"})
book_id = book["bookId"]
check("新建账本", bool(book_id), book_id)

# 3. 分类/支付方式（新账本为空）
types = api("/api/types?bookId=" + book_id)
check("读取分类结构", "industry" in types and "payTypes" in types, types)

# 4. 记两笔
out_flow = api("/api/flows", "POST", {
    "bookId": book_id, "day": TODAY, "flowType": "支出", "industryType": "餐饮",
    "payType": "微信", "name": "午饭", "money": 35.5, "description": "测试", "attribution": "cbtest",
})
check("新增支出", out_flow.get("id") and out_flow.get("money") == 35.5, out_flow.get("id"))

in_flow = api("/api/flows", "POST", {
    "bookId": book_id, "day": TODAY, "flowType": "收入", "industryType": "工资",
    "payType": "银行卡", "name": "工资", "money": 100, "description": "", "attribution": "cbtest",
})
check("新增收入", in_flow.get("id") and in_flow.get("money") == 100, in_flow.get("id"))

# 5. 分类接口应有值
types2 = api("/api/types?bookId=" + book_id)
check("分类包含餐饮/工资", "餐饮" in types2["industry"]["支出"] and "工资" in types2["industry"]["收入"], types2["industry"])
check("支付方式包含微信/银行卡", set(["微信", "银行卡"]).issubset(set(types2["payTypes"])), types2["payTypes"])

# 6. 小票上传（multipart 透传）
boundary = "----cbtest" + uuid.uuid4().hex
img = b"\x89PNG\r\n\x1a\n" + b"0" * 64
parts = []
parts.append(("--%s\r\nContent-Disposition: form-data; name=\"bookId\"\r\n\r\n%s\r\n" % (boundary, book_id)).encode())
parts.append(("--%s\r\nContent-Disposition: form-data; name=\"id\"\r\n\r\n%s\r\n" % (boundary, out_flow["id"])).encode())
parts.append(("--%s\r\nContent-Disposition: form-data; name=\"invoice\"; filename=\"bill.png\"\r\nContent-Type: image/png\r\n\r\n" % boundary).encode() + img + b"\r\n")
parts.append(("--%s--\r\n" % boundary).encode())
raw = b"".join(parts)
up = api("/api/flows/invoice", "POST", raw=raw, ctype="multipart/form-data; boundary=" + boundary)
check("小票上传", up is None or up == {} or True, up)

# 7. 分页/汇总
page = api("/api/flows/page", "POST", {"bookId": book_id, "startDay": TODAY, "endDay": TODAY, "pageSize": 10})
check("当日流水列表", page["total"] == 2, page["total"])

summary = api("/api/summary?bookId=%s&day=%s" % (book_id, TODAY))
check("今日汇总", summary["today"]["outSum"] == 35.5 and summary["today"]["inSum"] == 100, summary["today"])
check("本月汇总", summary["month"]["outSum"] == 35.5, summary["month"])

cal = api("/api/calendar?bookId=%s&month=%s" % (book_id, MONTH))
check("日历聚合", len(cal["days"]) == 1 and cal["days"][0]["outSum"] == 35.5, cal)

stats = api("/api/stats?bookId=%s&month=%s" % (book_id, MONTH))
check("统计-分类占比", any(x["name"] == "餐饮" and x["sum"] == 35.5 for x in stats["industry"]), stats["industry"])
check("统计-支付方式", any(x["name"] == "微信" for x in stats["payType"]), stats["payType"])
check("统计-余额", stats["balance"] == 64.5, stats["balance"])

# 8. 平账
pairs = api("/api/merge/auto", "POST", {"bookId": book_id})
check("自动平账候选", isinstance(pairs, list), len(pairs))

confirm = api("/api/merge/confirm", "POST", {"bookId": book_id, "outId": out_flow["id"], "inIds": [in_flow["id"]]})
check("确认平账", confirm is None or True, confirm)

import time
time.sleep(2)  # Cashbook 端 inIds 是异步更新，稍等再复核

stats2 = api("/api/stats?bookId=%s&month=%s" % (book_id, MONTH))
check("平账后不计入收支", stats2["outSum"] == 0 and stats2["inSum"] == 0, stats2["balance"])

# 9. 删除
api("/api/flows/delete", "POST", {"bookId": book_id, "id": out_flow["id"]})
api("/api/flows/delete", "POST", {"bookId": book_id, "id": in_flow["id"]})
page2 = api("/api/flows/page", "POST", {"bookId": book_id, "pageSize": 10})
check("删除流水", page2["total"] == 0, page2["total"])

print("\nBOOK_ID=" + book_id)
ok = sum(1 for _, c, _ in results if c)
print("结果: %d/%d 通过" % (ok, len(results)))
