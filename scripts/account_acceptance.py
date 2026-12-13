"""Additional browser lifecycle checks for a disposable, loopback-only account."""
import argparse
import secrets
import time
import uuid
from browser_acceptance import register, otp, local_origin, mail_message, expect, sync_playwright


def run(args):
    origin, mail = local_origin(args.origin), local_origin(args.mail)
    email = "mirror-test-" + uuid.uuid4().hex + "@example.invalid"
    phrase = secrets.token_urlsafe(24)
    updated = secrets.token_urlsafe(24)
    with sync_playwright() as pw:
        browser = pw.chromium.launch(executable_path=args.chrome)
        page = browser.new_page(color_scheme="dark")
        codes = register(page, origin, mail, email, phrase)
        old_message = mail_message(mail, email, "Financial Mirror account code")
        sibling = browser.new_page()
        sibling.goto(origin + "/auth/forgot")
        sibling.get_by_label("Email", exact=True).fill(email)
        sibling.get_by_role("button", name="Send reset code").click()
        for _ in range(30):
            message = mail_message(mail, email, "Financial Mirror account code")
            if message != old_message:
                break
            time.sleep(.25)
        assert message != old_message
        sibling.get_by_label("Email reset code").fill(message.strip().splitlines()[-1])
        sibling.get_by_label("Authenticator or recovery code").fill(codes[0])
        sibling.get_by_label("New password").fill(updated)
        sibling.get_by_role("button", name="Update password").click()
        expect(sibling.get_by_text("Password updated. Sign in again.")).to_be_visible()
        assert page.request.get(origin + "/api/connection").status == 401
        print("PASS Mailpit reset with recovery code and previous session revocation", flush=True)

        def login(tab, code):
            tab.goto(origin + "/auth/login")
            tab.get_by_label("Email", exact=True).fill(email)
            tab.get_by_label("Password", exact=True).fill(updated)
            tab.get_by_role("button", name="Continue", exact=True).click()
            tab.get_by_label("Authenticator or recovery code").fill(code)
            tab.get_by_role("button", name="Sign in", exact=True).click()
            expect(tab.get_by_role("heading", name="Link your phone")).to_be_visible()

        login(sibling, codes[1])
        sibling.goto(origin + "/settings/factor")
        secret = sibling.locator(".auth-card code").inner_text()
        sibling.get_by_label("Password", exact=True).fill(updated)
        sibling.get_by_label("Current authenticator or recovery code").fill(codes[2])
        sibling.get_by_label("New authenticator code").fill(otp(secret))
        sibling.get_by_role("button", name="Replace authenticator and end sessions").click()
        expect(sibling.get_by_role("heading", name="Save your recovery codes")).to_be_visible()
        new = sibling.locator(".code-list code").all_text_contents()
        assert len(new) == 8 and not set(new).intersection(codes)
        assert sibling.request.get(origin + "/api/connection").status == 401
        login(sibling, new[0])
        login(page, new[1])
        sibling.goto(origin + "/settings")
        sibling.get_by_role("button", name="Log out everywhere").click()
        for tab in (page, sibling):
            assert tab.request.get(origin + "/api/connection").status == 401
        print("PASS MFA replacement and two independent session revocations", flush=True)
        login(page, new[2])
        page.get_by_role("link", name="Delete account").click()
        page.get_by_label("Password", exact=True).fill(updated)
        page.get_by_label("Authenticator or recovery code").fill(new[3])
        page.get_by_label("Type DELETE to confirm").fill("DELETE")
        page.get_by_role("button", name="Permanently delete account").click()
        expect(page.get_by_role("heading", name="Account deleted")).to_be_visible()
        browser.close()
        print("PASS deletion before first live synchronization")


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--origin", default="http://127.0.0.1:8080")
    parser.add_argument("--mail", default="http://127.0.0.1:18025")
    parser.add_argument("--chrome")
    run(parser.parse_args())
