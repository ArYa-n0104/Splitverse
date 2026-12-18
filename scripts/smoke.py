#!/usr/bin/env python3
"""End-to-end smoke test against a running Splitmint (DEV_MODE=true, MAIL_ENABLED=false).
Reads verification links from the app log. Usage: smoke.py http://localhost:8080 /tmp/app.log (or a Mailpit URL like http://localhost:8025)"""
import http.cookiejar, json, re, sys, time, urllib.parse, urllib.request, uuid

BASE, LOG = sys.argv[1], sys.argv[2]

class Client:
    def __init__(self):
        self.jar = http.cookiejar.CookieJar()
        self.op = urllib.request.build_opener(urllib.request.HTTPCookieProcessor(self.jar))
        self.call("GET", "/api/auth/csrf")
    def xsrf(self):
        return next((c.value for c in self.jar if c.name == "XSRF-TOKEN"), "")
    def call(self, method, path, body=None, headers=None, raw=False):
        data = json.dumps(body).encode() if body is not None else None
        req = urllib.request.Request(BASE + path, data=data, method=method)
        req.add_header("Content-Type", "application/json")
        req.add_header("X-XSRF-TOKEN", self.xsrf())
        for k, v in (headers or {}).items(): req.add_header(k, v)
        try:
            with self.op.open(req) as r:
                b = r.read()
                return r.status, (b if raw else (json.loads(b) if b else None))
        except urllib.error.HTTPError as e:
            b = e.read()
            try: return e.code, json.loads(b)
            except Exception: return e.code, b

def verify_link(email):
    """Finds the newest verify link for this address: in Mailpit when given its URL, else in the app log (dev mode)."""
    for _ in range(30):
        time.sleep(0.3)
        if LOG.startswith("http"):
            q = urllib.parse.quote("to:" + email)
            with urllib.request.urlopen(f"{LOG}/api/v1/search?query={q}") as r:
                msgs = json.loads(r.read()).get("messages", [])
            toks = []
            for m in msgs[:1]:
                with urllib.request.urlopen(f"{LOG}/api/v1/message/{m['ID']}") as r:
                    toks = re.findall(r"verify-email\?token=([A-Za-z0-9_-]+)", json.loads(r.read())["Text"])
        else:
            toks = re.findall(r"verify-email\?token=([A-Za-z0-9_-]+)", open(LOG).read())
        if toks:
            return toks[-1]
    raise SystemExit("no verification email found for " + email)

def signup(name, email, pw="a long passphrase 42"):
    c = Client()
    s, _ = c.call("POST", "/api/auth/register", {"email": email, "displayName": name, "password": pw})
    assert s == 202, s
    s, b = c.call("POST", "/api/auth/verify-email", {"token": verify_link(email)})
    assert s == 200, (s, b)
    s, me = c.call("POST", "/api/auth/login", {"email": email, "password": pw})
    assert s == 200, (s, me)
    return c, me

def check(cond, msg):
    print(("PASS " if cond else "FAIL ") + msg)
    if not cond: sys.exit(1)

tag = uuid.uuid4().hex[:6]
a, me_a = signup("Asha", f"asha.{tag}@example.com")
b, me_b = signup("Bilal", f"bilal.{tag}@example.com")
c, me_c = signup("Chen", f"chen.{tag}@example.com")
check(me_a["displayName"] == "Asha", "sign up, verify and sign in")

s, g = a.call("POST", "/api/groups", {"name": "Goa trip", "kind": "TRIP", "defaultCurrency": "INR",
                                      "members": [{"email": me_b["email"]}, {"email": me_c["email"]}]})
check(s == 201 and len(g["members"]) == 3, "create group with 3 members")
gid = g["group"]["id"]

s, e = a.call("POST", "/api/expenses", {"groupId": gid, "description": "Beach shack dinner", "category": "food",
       "currency": "INR", "totalMinor": 100000, "date": "2026-12-10", "splitType": "EQUAL",
       "payers": [{"userId": me_a["id"], "amountMinor": 100000}],
       "shares": [{"userId": me_a["id"]}, {"userId": me_b["id"]}, {"userId": me_c["id"]}]},
       headers={"Idempotency-Key": "dinner-" + tag})
check(s == 201 and sum(x["amountMinor"] for x in e["shares"]) == 100000, "equal split of 1000.00 among 3 sums exactly")
s2, e2 = a.call("POST", "/api/expenses", {"groupId": gid, "description": "Beach shack dinner", "category": "food",
       "currency": "INR", "totalMinor": 100000, "date": "2026-12-10", "splitType": "EQUAL",
       "payers": [{"userId": me_a["id"], "amountMinor": 100000}],
       "shares": [{"userId": me_a["id"]}, {"userId": me_b["id"]}, {"userId": me_c["id"]}]},
       headers={"Idempotency-Key": "dinner-" + tag})
check(s2 == 200 and e2["id"] == e["id"], "retry with same Idempotency-Key returns the same expense")

s, e3 = b.call("POST", "/api/expenses", {"groupId": gid, "description": "Scooter rental", "category": "transport",
       "currency": "INR", "totalMinor": 60000, "date": "2026-12-11", "splitType": "PERCENT",
       "payers": [{"userId": me_b["id"], "amountMinor": 40000}, {"userId": me_c["id"], "amountMinor": 20000}],
       "shares": [{"userId": me_a["id"], "value": 5000}, {"userId": me_b["id"], "value": 2500}, {"userId": me_c["id"], "value": 2500}]})
check(s == 201, "percent split with two payers")

s, gd = a.call("GET", f"/api/groups/{gid}")
print("   debts:", [(d["from"][:4], d["to"][:4], d["amount"]) for d in gd["debts"]], "net:", gd["net"])
check(sum(gd["net"]["INR"].values()) == 0, "group net balances sum to zero")

s, dash = b.call("GET", "/api/dashboard")
check(s == 200 and dash["totals"], "dashboard totals")

# Authorization: an outsider can't see the group or its expenses
d, me_d = signup("Dev", f"dev.{tag}@example.com")
s, _ = d.call("GET", f"/api/groups/{gid}"); check(s == 404, "outsider gets 404 for the group")
s, _ = d.call("GET", f"/api/expenses/{e['id']}"); check(s == 404, "outsider gets 404 for the expense")
s, _ = d.call("POST", "/api/expenses", {"groupId": gid, "description": "x", "currency": "INR", "totalMinor": 100,
              "date": "2026-12-10", "splitType": "EQUAL", "payers": [{"userId": me_d["id"], "amountMinor": 100}],
              "shares": [{"userId": me_d["id"]}]})
check(s == 404, "outsider can't add an expense to the group")

# Settle up
debt = next(x for x in gd["debts"] if x["from"] == me_c["id"] or x["to"] == me_c["id"])
s, _ = c.call("POST", "/api/payments", {"groupId": gid, "fromUserId": debt["from"], "toUserId": debt["to"],
              "currency": "INR", "amountMinor": debt["amount"]})
check(s == 201, "record a settle-up payment")

# Optimistic locking
s, cur = a.call("GET", f"/api/expenses/{e['id']}")
body = {"groupId": gid, "description": "Dinner (edited)", "category": "food", "currency": "INR", "totalMinor": 90000,
        "date": "2026-12-10", "splitType": "EQUAL", "payers": [{"userId": me_a["id"], "amountMinor": 90000}],
        "shares": [{"userId": me_a["id"]}, {"userId": me_b["id"]}, {"userId": me_c["id"]}], "version": cur["version"]}
s, _ = a.call("PUT", f"/api/expenses/{e['id']}", body); check(s == 200, "edit expense")
s, _ = b.call("PUT", f"/api/expenses/{e['id']}", body); check(s == 409, "stale edit is rejected with 409")

s, feed = b.call("GET", "/api/activity"); check(s == 200 and len(feed) >= 3, "activity feed")
s, n = b.call("GET", "/api/activity/unread-count"); check(n["unread"] >= 1, "unread notifications")
s, res = a.call("GET", "/api/search?q=scoot"); check(len(res["items"]) == 1, "search")
s, csv = a.call("GET", f"/api/groups/{gid}/export.csv", raw=True); check(s == 200 and b"Scooter" in csv, "CSV export")
s, _ = a.call("POST", "/api/auth/logout"); s, _ = a.call("GET", "/api/me"); check(s == 401, "signed out")
print("ALL SMOKE CHECKS PASSED")
