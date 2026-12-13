"""Local Chromium acceptance, using disposable accounts and fictional webhook events."""
import argparse
import base64
import datetime as dt
import hashlib
import hmac
import json
import os
from pathlib import Path
import re
import subprocess
import time
from urllib.request import urlopen
from urllib.parse import urlsplit
import uuid


from playwright.sync_api import expect, sync_playwright


def local_origin(url):
    parts = urlsplit(url)
    if parts.hostname not in {"127.0.0.1", "localhost"} or parts.scheme != "http":
        raise ValueError("Browser fixtures are for a loopback HTTP deployment only.")
    return url.rstrip("/")


def mail_message(origin, email, subject):
    deadline = time.monotonic() + 35
    while time.monotonic() < deadline:
        with urlopen(origin + "/api/v1/messages") as response:
            messages = json.load(response)["messages"]
        for message in messages:
            if message["Subject"] == subject and email in {person["Address"] for person in message["To"]}:
                with urlopen(origin + "/api/v1/message/" + message["ID"]) as response:
                    return json.load(response)["Text"]
        time.sleep(.25)
    raise AssertionError("No matching message arrived at Mailpit.")


def otp(setup_key):
    step = int(time.time()) // 30
    digest = hmac.new(base64.b32decode(setup_key), step.to_bytes(8, "big"), hashlib.sha1).digest()
    offset = digest[-1] & 15
    return str((int.from_bytes(digest[offset:offset + 4], "big") & 0x7fffffff) % 1000000).zfill(6)


def envelope(profile, branch, merchant=None, source_id="txn_1", amount="42.53", days_ago=0):
    now = dt.datetime.now(dt.timezone(dt.timedelta(hours=5, minutes=30))).replace(tzinfo=None)
    date = (now - dt.timedelta(days=days_ago)).isoformat()
    stamp = now.isoformat()
    is_test = branch == "test"
    body = {
        "schema_version": "1.0",
        "generated_at": stamp,
        "app": {"name": "PennyWise", "version": "2.28.0"},
        "profile": {"id": profile, "name": "Fictional phone"},
        "request": {"range": "test" if is_test else "since_last_success",
                    "start": (now - dt.timedelta(minutes=1)).isoformat() if is_test else "1970-01-01T00:00",
                    "end": stamp, "currency": "INR", "data_types": ["transactions", "accounts"]},
        "batch": {"id": str(uuid.uuid4()), "index": 1, "count": 1},
        "transactions": [], "accounts": [], "budgets": [], "subscriptions": [],
    }
    if is_test or merchant:
        body["transactions"].append({
            "id": "test_txn_1" if is_test else source_id, "action": "upsert",
            "amount": "250" if is_test else amount,
            "currency": "INR", "merchant": "Webhook Test Merchant" if is_test else merchant,
            "category": "Food", "transaction_type": "EXPENSE", "date_time": date,
            "updated_at": stamp, "bank_name": "Sample Bank", "account_last4": "1234",
        })
        body["accounts"].append({
            "id": "test_account" if is_test else "account_Sample Bank_1234",
            "bank_name": "Sample Bank", "account_last4": "1234", "balance": "5000.02",
            "currency": "INR", "is_credit_card": False, "is_wallet": False, "is_loan": False,
            "timestamp": stamp,
        })
    return body


def webhook(request, origin, branch, token, body):
    return request.post(origin + "/webhook/pennywise/" + branch, data=body,
                        headers={"X-Mirror-Token": token})


def register(page, origin, mail, email, password):
    page.goto(origin + "/auth/register")
    page.get_by_label("Email", exact=True).fill(email)
    page.get_by_label("Password", exact=True).fill(password)
    page.get_by_role("button", name="Create account").click()
    expect(page.get_by_role("heading", name="Verify your email")).to_be_visible()
    token = mail_message(mail, email, "Financial Mirror account code").strip().splitlines()[-1]
    page.get_by_label("Verification code").fill(token)
    page.get_by_label("Confirm your chosen password").fill(password)
    page.get_by_role("button", name="Verify email").click()
    expect(page.get_by_text("Email verified. Sign in to continue.")).to_be_visible()
    page.get_by_label("Email", exact=True).fill(email)
    page.get_by_label("Password", exact=True).fill(password)
    page.get_by_role("button", name="Continue", exact=True).click()
    expect(page.get_by_role("heading", name="Set up your authenticator")).to_be_visible()
    expect(page.get_by_role("img", name="Authenticator enrollment QR code")).to_be_visible()
    assert page.context.request.get(origin + "/api/connection").status == 401
    page.get_by_label("Authenticator code").fill(otp(page.locator("#setup-key").inner_text()))
    page.get_by_role("button", name="Confirm authenticator").click()
    expect(page.get_by_role("heading", name="Save your recovery codes")).to_be_visible()
    recovery = page.locator(".code-list code").all_text_contents()
    assert len(recovery) == 8
    page.get_by_role("link", name="Continue to profile").click()
    page.get_by_label("Display name").fill("Fictional test")
    page.get_by_label("Employment").select_option("student")
    page.get_by_label("Income pattern").select_option("regular")
    page.get_by_role("button", name="Save and continue").click()
    expect(page.get_by_role("heading", name="Link your phone")).to_be_visible()
    return recovery


def connect(page, origin, profile):
    page.get_by_role("checkbox").check()
    page.get_by_role("button", name="Create test credential").click()
    test = page.locator("#credential").inner_text()
    response = webhook(page.request, origin, "test", test, envelope(profile, "test"))
    assert response.status == 204
    expect(page.get_by_text("Connectivity verified.", exact=False)).to_be_visible(timeout=12000)
    assert not page.locator("#credential").count()
    page.get_by_role("checkbox").check()
    page.get_by_role("button", name="Create or rotate live credential").click()
    live = page.locator("#credential").inner_text()
    assert live != test
    assert webhook(page.request, origin, "live", live, envelope(profile, "test")).status == 400
    assert page.request.get(origin + "/api/connection").json()["state"] == "AWAITING_FIRST_SYNC"
    return live


def change_sample_freshness(args, email, seconds_old):
    if not re.fullmatch(r"mirror-test-[a-f0-9]+@example[.]invalid", email):
        raise ValueError("Only this run's disposable sample is eligible.")
    sql = f"""
        update integration set last_success=clock_timestamp() - interval '{int(seconds_old)} seconds'
        where owner_id=(select id from owner where email = '{email}');
    """
    completed = subprocess.run([args.psql, "-X", "-h", "127.0.0.1", "-p", "55432", "-U", "mirror",
                                "-d", "mirror", "-v", "ON_ERROR_STOP=1", "-c", sql],
                               check=True, capture_output=True, text=True)
    assert "UPDATE 1" in completed.stdout


def run(args):
    origin, mail = local_origin(args.origin), local_origin(args.mail)
    email = "mirror-test-" + uuid.uuid4().hex + "@example.invalid"
    password = "Fictional browser account passphrase"
    profile = str(uuid.uuid4())
    with sync_playwright() as playwright:
        browser = playwright.chromium.launch(executable_path=args.chrome)
        context = browser.new_context(color_scheme="light")
        page = context.new_page()
        errors = []
        page.on("pageerror", lambda error: errors.append(str(error)))
        response = page.goto(origin)
        assert response.status == 200
        expect(page.get_by_role("heading", name="See where your money goes.")).to_be_visible()
        page.get_by_role("link", name="Try simulation").click()
        expect(page.get_by_role("heading", name="Spending overview")).to_be_visible()
        def audit():
            if not args.axe:
                return
            page.evaluate(args.axe.read_text(encoding="utf-8"))
            violations = page.evaluate("""
                async () => (await axe.run({runOnly: ['wcag2a','wcag2aa','wcag21a','wcag21aa']}))
                    .violations.map(item => ({id:item.id, targets:item.nodes.flatMap(node => node.target)}))
            """)
            assert not violations, violations
        audit()
        assert page.evaluate("getComputedStyle(document.body).backgroundColor") == "rgb(246, 245, 238)"
        page.get_by_role("button", name="Dark mode").click()
        page.reload()
        assert page.evaluate("getComputedStyle(document.body).backgroundColor") == "rgb(13, 17, 26)"
        assert page.locator(".chart-panel").evaluate("el => getComputedStyle(el).backgroundColor") == "rgb(22, 30, 45)"
        assert page.locator(".segment.c0").evaluate("el => getComputedStyle(el).stroke") == "rgb(101, 157, 245)"
        audit()
        if args.chart_screenshot:
            page.locator(".chart-panel").screenshot(path=args.chart_screenshot.with_name("simulation-dark.png"))
        page.get_by_role("button", name="Light mode").click()
        if args.chart_screenshot:
            page.locator(".chart-panel").screenshot(path=args.chart_screenshot)
        chart_slice = page.locator("svg a").first
        chart_slice.focus()
        page.keyboard.press("Enter")
        expect(page.locator("#transactions h2")).to_have_text("Food & dining")
        expect(page.locator("#transactions")).to_contain_text("Corner cafe")
        assert page.evaluate("document.documentElement.scrollWidth === window.innerWidth")
        page.get_by_role("link", name="Report history", exact=True).click()
        expect(page.get_by_role("heading", name="Weekly report history")).to_be_visible()
        page.locator(".history-list a").first.click()
        expect(page.get_by_role("heading", name="Spending by category")).to_be_visible()

        with browser.new_context(viewport={"width":390, "height":844}, is_mobile=True, has_touch=True,
                                 reduced_motion="reduce", java_script_enabled=False) as mobile:
            mobile_page = mobile.new_page()
            mobile_page.goto(origin + "/simulation")
            mobile_page.locator(".legend a").first.tap()
            expect(mobile_page.locator("#transactions h2")).to_have_text("Food & dining")
            assert mobile_page.evaluate("document.documentElement.scrollWidth === window.innerWidth")
            if args.screenshot:
                mobile_page.goto(origin + "/simulation")
                mobile_page.screenshot(path=args.screenshot, full_page=False)

        for width in (320, 390, 768, 1024, 1440):
            page.set_viewport_size({"width":width, "height":850})
            for route in ("/", "/privacy", "/auth/login", "/simulation", "/simulation?period=year"):
                page.goto(origin + route)
                assert page.evaluate("document.documentElement.scrollWidth === window.innerWidth"), (width, route)
        page.get_by_role("button", name="Dark mode").click()
        for route in ("/", "/auth/register", "/auth/login", "/privacy", "/auth/forgot", "/auth/reset"):
            page.goto(origin + route)
            audit()
        print("PASS themes, layouts, public pages and chart navigation", flush=True)
        recovery = register(page, origin, mail, email, password)
        audit()
        live = connect(page, origin, profile)
        body = envelope(profile, "live", "Fictional River Cafe")
        assert webhook(page.request, origin, "live", live, body).status == 204
        assert webhook(page.request, origin, "live", live, body).status == 204
        response = page.goto(origin + "/dashboard")
        assert response.headers["cache-control"] == "no-store"
        expect(page.get_by_text("Fictional River Cafe", exact=True)).to_be_visible()
        page.locator("svg a").first.focus()
        page.keyboard.press("Enter")
        expect(page.locator("#transactions h2")).to_have_text("Food & dining")
        page.reload()
        expect(page.locator("#transactions")).to_contain_text("42.53")
        assert all(cookie["httpOnly"] and cookie["sameSite"] == "Strict" and cookie["expires"] == -1
                   for cookie in context.cookies() if cookie["name"] == "MIRROR_SESSION")

        audit()
        page.locator("td summary").first.click()
        page.locator("td select").first.select_option("Shopping")
        page.locator("td button").first.click()
        expect(page.locator("tbody tr").first.locator("td span")).to_have_text("Shopping")
        context.set_offline(True)
        expect(page.locator("[data-monitor=dashboard]")).to_have_count(0)
        assert "Fictional River Cafe" not in page.content()
        context.set_offline(False)
        expect(page.get_by_text("Fictional River Cafe", exact=True)).to_be_visible(timeout=14000)
        assert set(page.evaluate("Object.keys(localStorage)")) <= {"mirror-theme"}
        assert not page.evaluate("Object.keys(sessionStorage)")
        assert not page.evaluate("caches.keys()")
        print("PASS offline scrub, online recovery, category correction, client storage", flush=True)
        india = dt.datetime.now(dt.timezone(dt.timedelta(hours=5, minutes=30)))
        historical = envelope(profile, "live", "Fictional Past Cafe", "txn_2", "19.20", india.weekday() + 1)
        assert webhook(page.request, origin, "live", live, historical).status == 204
        expect(page.request.get(origin + "/reports")).to_be_ok()
        notice = mail_message(mail, email, "Weekly financial report")
        assert "Your weekly financial report is ready. Sign in to view it." in notice
        assert "Fictional" not in notice and "₹" not in notice
        page.goto(origin + "/reports")
        expect(page.locator(".history-list a").first).to_be_visible()
        page.goto(origin + "/dashboard")
        history = context.new_page()
        history.goto(origin + "/dashboard?period=year")
        history.goto(origin + "/privacy")
        tab = context.new_page()
        tab.goto(origin + "/dashboard")
        change_sample_freshness(args, email, 86397)
        for candidate in (page, tab):
            candidate.bring_to_front()
            candidate.evaluate("document.dispatchEvent(new Event('visibilitychange'))")
            expect(candidate.get_by_role("heading", name="Financial views paused")).to_be_visible(timeout=22000)
            assert "Fictional River Cafe" not in candidate.content()
        expect(page.get_by_role("link", name="Resynchronize")).to_be_visible(timeout=9000)
        audit()
        history.go_back()
        expect(history.get_by_role("heading", name="Financial views paused")).to_be_visible()
        assert "Fictional River Cafe" not in history.content()
        history.go_forward()
        history.go_back()
        assert "Fictional River Cafe" not in history.content()
        assert page.request.get(origin + "/reports").status == 403
        print("PASS multi-tab expiry, locked state and back/forward", flush=True)
        assert webhook(page.request, origin, "live", live, envelope(profile, "live")).status == 204
        expect(page.get_by_role("link", name="Open overview")).to_be_visible(timeout=13000)
        page.get_by_role("link", name="Open overview").click()
        expect(page.get_by_text("Fictional River Cafe", exact=True)).to_be_visible()

        fresh_context = browser.new_context()
        assert fresh_context.request.get(origin + "/api/connection").status == 401
        fresh_context.close()
        restored = browser.new_context(storage_state=context.storage_state())
        assert restored.request.get(origin + "/api/connection").status == 200
        restored.close()
        previous = context.new_page()
        previous.goto(origin + "/dashboard")
        old_marker = previous.locator("[data-monitor]").get_attribute("data-view")
        page.get_by_role("button", name="Log out", exact=True).click()
        assert page.request.get(origin + "/api/connection").status == 401
        page.goto(origin + "/auth/login")
        page.get_by_label("Email", exact=True).fill(email)
        page.get_by_label("Password", exact=True).fill(password)
        page.get_by_role("button", name="Continue", exact=True).click()
        page.get_by_label("Authenticator or recovery code").fill(recovery[0])
        page.get_by_role("button", name="Sign in", exact=True).click()
        expect(page.get_by_role("heading", name="Spending overview")).to_be_visible()
        assert old_marker and page.request.get(origin + "/api/connection").json()["view"] != old_marker
        previous.bring_to_front()
        previous.evaluate("document.dispatchEvent(new Event('visibilitychange'))")
        expect(previous.locator("[data-monitor=dashboard]")).to_have_count(0, timeout=17000)
        previous.wait_for_url(re.compile(r"/(connection|auth/login)$"), wait_until="domcontentloaded")
        assert "Fictional River Cafe" not in previous.content()
        previous.close()
        page.bring_to_front()
        page.goto(origin + "/settings")
        audit()
        page.goto(origin + "/account/delete")
        audit()
        page.get_by_label("Password", exact=True).fill(password)
        page.get_by_label("Authenticator or recovery code").fill(recovery[1])
        page.get_by_label("Type DELETE to confirm").fill("DELETE")
        page.get_by_role("button", name="Permanently delete account").click()
        expect(page.get_by_role("heading", name="Account deleted")).to_be_visible()
        assert page.request.get(origin + "/api/connection").status == 401
        assert webhook(page.request, origin, "live", live, body).status == 401
        assert not errors, "Browser reported JavaScript errors."
        browser.close()
    print("PASS: Chromium landing, keyboard SVG drill-down, mobile no-JS view, registration, real SMTP capture, MFA, onboarding, authenticated financial view, reports, multi-tab lock/resync, logout, recovery code and deletion.")


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--origin", default="http://127.0.0.1:8080")
    parser.add_argument("--mail", default="http://127.0.0.1:18025")
    parser.add_argument("--chrome")
    parser.add_argument("--psql", default="psql")
    parser.add_argument("--screenshot", type=Path)
    parser.add_argument("--chart-screenshot", type=Path)
    parser.add_argument("--axe", type=Path, help="Optional official axe-core script for the fictional overview")
    args = parser.parse_args()
    if not os.environ.get("PGPASSWORD"):
        parser.error("PGPASSWORD is required for the disposable browser staleness scenario.")
    run(args)
