#!/usr/bin/env python3
"""Fills a running Splitmint (DEV_MODE=true, MAIL_ENABLED=false) with demo data for screenshots and demos.
Usage: seed_demo.py http://localhost:8080 /tmp/app.log (or a Mailpit URL like http://localhost:8025)   -> prints the demo sign-in."""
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


tag = uuid.uuid4().hex[:4]
PW = "demo passphrase 2026"
meera, m = signup("Meera Iyer", f"meera.{tag}@example.com", PW)
kabir, k = signup("Kabir Shah", f"kabir.{tag}@example.com", PW)
tara, t = signup("Tara Fernandes", f"tara.{tag}@example.com", PW)
ishaan, i = signup("Ishaan Rao", f"ishaan.{tag}@example.com", PW)

def ok(r, what):
    s, b = r
    assert s in (200, 201, 204), (what, s, b)
    return b

flat = ok(meera.call("POST", "/api/groups", {"name": "Flat 4B", "kind": "HOME", "defaultCurrency": "INR",
          "members": [{"email": k["email"]}, {"email": t["email"]}]}), "flat")["group"]["id"]
goa = ok(meera.call("POST", "/api/groups", {"name": "Goa trip", "kind": "TRIP", "defaultCurrency": "INR",
          "members": [{"email": k["email"]}, {"email": t["email"]}, {"email": i["email"]}]}), "goa")["group"]["id"]
ok(kabir.call("PATCH", f"/api/groups/{goa}", {"simplifyDebts": True}), "simplify")

def exp(c, group, desc, cat, total, payers, split, shares, date, cur="INR", repeat="NONE", notes=None):
    return ok(c.call("POST", "/api/expenses", {"groupId": group, "description": desc, "category": cat, "currency": cur,
        "totalMinor": total, "date": date, "notes": notes, "splitType": split, "payers": payers, "shares": shares,
        "repeat": repeat}, {"Idempotency-Key": uuid.uuid4().hex}), desc)

ppl3 = [m["id"], k["id"], t["id"]]
ppl4 = ppl3 + [i["id"]]
eq = lambda ids: [{"userId": x, "value": None} for x in ids]
exp(meera, flat, "December rent", "rent", 4500000, [{"userId": m["id"], "amountMinor": 4500000}], "SHARES",
    [{"userId": m["id"], "value": 2}, {"userId": k["id"], "value": 1}, {"userId": t["id"], "value": 1}], "2026-12-01", repeat="MONTHLY",
    notes="Meera has the big room, so 2 shares.")
exp(kabir, flat, "Electricity bill", "utilities", 318700, [{"userId": k["id"], "amountMinor": 318700}], "EQUAL", eq(ppl3), "2026-12-05")
exp(tara, flat, "Groceries from the market", "groceries", 214050, [{"userId": t["id"], "amountMinor": 214050}], "EXACT",
    [{"userId": m["id"], "value": 80000}, {"userId": k["id"], "value": 64050}, {"userId": t["id"], "value": 70000}], "2026-12-12")
exp(meera, flat, "Wi-Fi", "utilities", 99900, [{"userId": m["id"], "amountMinor": 99900}], "EQUAL", eq(ppl3), "2026-12-03", repeat="MONTHLY")

exp(ishaan, goa, "Train tickets", "transport", 1236000, [{"userId": i["id"], "amountMinor": 1236000}], "EQUAL", eq(ppl4), "2026-11-20")
exp(meera, goa, "Beach shack dinner", "food", 684000, [{"userId": m["id"], "amountMinor": 400000}, {"userId": k["id"], "amountMinor": 284000}],
    "PERCENT", [{"userId": m["id"], "value": 3000}, {"userId": k["id"], "value": 2000}, {"userId": t["id"], "value": 2500}, {"userId": i["id"], "value": 2500}], "2026-11-22")
stay = exp(tara, goa, "Homestay, 3 nights", "stay", 2400000, [{"userId": t["id"], "amountMinor": 2400000}], "ADJUSTMENT",
    [{"userId": m["id"], "value": 0}, {"userId": k["id"], "value": 0}, {"userId": t["id"], "value": 0}, {"userId": i["id"], "value": 150000}], "2026-11-21",
    notes="Ishaan took the room with the balcony.")
exp(kabir, goa, "Scooter rental", "transport", 300000, [{"userId": k["id"], "amountMinor": 300000}], "EQUAL", eq([m["id"], k["id"]]), "2026-11-23")
exp(meera, goa, "Return flight seat upgrade", "travel", 4500, [{"userId": m["id"], "amountMinor": 4500}], "EQUAL", eq([m["id"]]), "2026-11-24", cur="EUR")
ok(ishaan.call("POST", f"/api/expenses/{stay['id']}/comments", {"body": "Worth it for the sunrise view"}), "comment")
ok(meera.call("POST", f"/api/expenses/{stay['id']}/comments", {"body": "Booking again next year!"}), "comment2")
ok(kabir.call("POST", "/api/payments", {"groupId": goa, "fromUserId": k["id"], "toUserId": i["id"], "currency": "INR",
    "amountMinor": 200000, "date": "2026-11-28", "notes": "UPI"}, {"Idempotency-Key": uuid.uuid4().hex}), "payment")
# A few earlier months so Insights has a story to tell.
for month, (groc, power) in {"2026-08": (186000, 241000), "2026-09": (201500, 262300), "2026-10": (178900, 298800), "2026-11": (232000, 305600)}.items():
    exp(tara, flat, "Groceries", "groceries", groc, [{"userId": t["id"], "amountMinor": groc}], "EQUAL", eq(ppl3), f"{month}-10")
    exp(kabir, flat, "Electricity bill", "utilities", power, [{"userId": k["id"], "amountMinor": power}], "EQUAL", eq(ppl3), f"{month}-05")
exp(meera, flat, "Pizza night", "food", 156000, [{"userId": m["id"], "amountMinor": 156000}], "EQUAL", eq(ppl3), "2026-10-18")
# UPI IDs (made-up handles) so settle-up offers "Pay with UPI".
for c, who in ((meera, "meera.iyer@okdemo"), (kabir, "kabir.shah@okdemo"), (tara, "tara.f@okdemo")):
    ok(c.call("PUT", "/api/me/upi", {"upiId": who, "password": PW}), "upi")
ok(meera.call("POST", "/api/reminders", {"toUserId": k["id"], "groupId": flat}), "reminder")
ok(meera.call("POST", "/api/friends", {"email": f"dev.{tag}@example.com", "name": "Dev Malhotra"}), "invite")
print(json.dumps({"email": m["email"], "password": PW, "flat": flat, "goa": goa, "stay": stay["id"], "kabir": k["id"], "kabirEmail": k["email"], "taraEmail": t["email"]}))
