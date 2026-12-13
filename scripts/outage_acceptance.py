"""Windows loopback-only outage drill. Creates and stops only its own processes."""
import argparse
import base64
import os
from pathlib import Path
import secrets
import socket
import subprocess
import tempfile
import time
import uuid
from urllib.request import urlopen
from browser_acceptance import connect, register, webhook, envelope, expect, sync_playwright


def port():
    with socket.socket() as sock:
        sock.bind(("127.0.0.1", 0))
        return str(sock.getsockname()[1])


def drill(args, tmp):
    pg, web = port(), port()
    assert pg != web
    origin = "http://127.0.0.1:" + web
    password = secrets.token_urlsafe(32)
    pwfile = tmp / "init.txt"
    pwfile.write_text(password, encoding="ascii")
    data = tmp / "pg"
    env = {k:v for k,v in os.environ.items() if not k.upper().startswith(
        ("SPRING_", "DATABASE_", "MIGRATION_", "SMTP_", "PG", "SERVER_", "MIRROR_"))}
    env.update(PGPASSWORD=password, HTTP_BIND="127.0.0.1", HTTP_PORT=web, SITE_ORIGIN=origin,
               COOKIE_SECURE="false", MFA_KEY=base64.b64encode(os.urandom(32)).decode(),
               DATABASE_URL="jdbc:postgresql://127.0.0.1:" + pg + "/postgres",
               DATABASE_USER="mirror", DATABASE_PASSWORD=password, SMTP_HOST="127.0.0.1",
               SMTP_PORT="11025", REPORT_FIRST_POLL_MILLIS="3600000")

    def run(name, *cmd):
        # Windows postgres inherits the launch handles. A capture pipe can
        # remain open until server exit, so use a file for pg_ctl startup.
        if name == "pg_ctl" and cmd[-1] == "start":
            with (tmp / "pgctl.log").open("ab") as log:
                subprocess.run([args.pg / "pg_ctl.exe", *cmd], cwd=tmp, env=env,
                               stdout=log, stderr=subprocess.STDOUT, check=True, timeout=50)
            return ""
        result = subprocess.run([args.pg / (name + ".exe"), *cmd], cwd=tmp, env=env,
                                capture_output=True, text=True, timeout=50)
        if result.returncode:
            raise RuntimeError(name + " failed " + result.stderr[-400:])
        return result.stdout.strip()

    def sql(statement):
        return run("psql", "-XAtq", "-h", "127.0.0.1", "-p", pg, "-U", "mirror", "-d", "postgres",
                   "-v", "ON_ERROR_STOP=1", "-c", statement)

    def start_db():
        run("pg_ctl", "-D", data, "-l", tmp / "db.log", "-o", "-h 127.0.0.1 -p " + pg, "-w", "start")

    def stop_db():
        run("pg_ctl", "-D", data, "-m", "fast", "-w", "stop")

    def start_app():
        with (tmp / "app.log").open("ab") as log:
            process = subprocess.Popen([args.java, "-Djava.awt.headless=true", "-jar", args.jar],
                                       cwd=tmp, env=env, stdout=log, stderr=subprocess.STDOUT)
        for _ in range(100):
            if process.poll() is not None:
                break
            try:
                with urlopen(origin + "/health", timeout=2) as response:
                    if response.status == 200:
                        return process
            except OSError:
                time.sleep(.35)
        process.terminate()
        process.wait(timeout=10)
        raise RuntimeError("Test application startup failed")

    run("initdb", "-D", data, "-U", "mirror", "--pwfile", pwfile, "-A", "scram-sha-256",
        "--locale=C", "--encoding=UTF8", "--no-sync")
    pwfile.unlink()
    app = None
    try:
        start_db()
        app = start_app()
        print("PASS isolated clean database and packaged application startup", flush=True)
        with sync_playwright() as pw:
            browser = pw.chromium.launch(executable_path=args.chrome)
            page = browser.new_page(color_scheme="dark")
            phone = pw.request.new_context()
            email = "mirror-test-" + uuid.uuid4().hex + "@example.invalid"
            phrase = secrets.token_urlsafe(24)
            profile = str(uuid.uuid4())
            codes = register(page, origin, "http://127.0.0.1:18025", email, phrase)
            live = connect(page, origin, profile)
            sample = "Fictional outage cafe"
            body = envelope(profile, "live", sample)
            status_url = origin + "/api/connection"
            assert webhook(phone, origin, "live", live, body).status == 204
            page.goto(origin + "/dashboard")
            expect(page.get_by_text(sample, exact=True)).to_be_visible()
            stamp = page.request.get(status_url).json()["lastSuccess"]
            stop_db()
            time.sleep(1)
            for route in ("/dashboard", "/reports", "/api/connection", "/health"):
                result = page.request.get(origin + route)
                assert result.status == 503, (route, result.status)
                assert sample not in result.text() and "Exception" not in result.text()
            retry = envelope(profile, "live", "Fictional retry", "txn_2")
            result = webhook(phone, origin, "live", live, retry)
            assert result.status == 503, result.status
            expect(page.locator("[data-monitor=dashboard]")).to_have_count(0, timeout=22000)
            assert sample not in page.content()
            start_db()
            expect(page.get_by_text(sample, exact=True)).to_be_visible(timeout=25000)
            assert page.request.get(status_url).json()["lastSuccess"] == stamp
            assert sql("select count(*) from ledger_entry") == "1"
            assert webhook(phone, origin, "live", live, retry).status == 204
            assert sql("select count(*) from ledger_entry") == "2"
            print("PASS PostgreSQL outage, 503, dashboard scrub, unchanged clock and durable retry", flush=True)
            app.terminate()
            app.wait(timeout=10)
            page.evaluate("document.dispatchEvent(new Event('visibilitychange'))")
            expect(page.locator("[data-monitor=dashboard]")).to_have_count(0, timeout=20000)
            assert sample not in page.content()
            sql("update integration set last_success=now()-interval '17 days'")
            old = sql("select last_success from integration")
            stop_db()
            start_db()
            app = start_app()
            assert sql("select last_success from integration") == old
            assert page.request.get(status_url).status == 401
            page.goto(origin + "/auth/login")
            page.get_by_label("Email", exact=True).fill(email)
            page.get_by_label("Password", exact=True).fill(phrase)
            page.get_by_role("button", name="Continue", exact=True).click()
            page.get_by_label("Authenticator or recovery code").fill(codes[0])
            page.get_by_role("button", name="Sign in", exact=True).click()
            expect(page.get_by_role("heading", name="Financial views paused")).to_be_visible()
            assert sample not in page.content()
            assert sql("select count(*) from ledger_entry") == "2"
            assert webhook(phone, origin, "live", live, envelope(profile, "test")).status == 400
            assert webhook(phone, origin, "live", live, body).status == 204
            assert page.request.get(status_url).json()["state"] == "LOCKED"
            assert page.request.get(origin + "/reports").status == 403
            assert sql("select last_success from integration") == old
            assert webhook(phone, origin, "live", live, envelope(profile, "live", sample)).status == 204
            assert sample in page.request.get(origin + "/dashboard").text()
            print("PASS backend outage, both restarts, persisted lock, replay denial and live recovery", flush=True)
            sql("update integration set last_success=now()-interval '25 hours'")
            page.goto(origin + "/dashboard")
            page.get_by_role("link", name="Delete account").click()
            page.get_by_label("Password", exact=True).fill(phrase)
            page.get_by_label("Authenticator or recovery code").fill(codes[1])
            page.get_by_label("Type DELETE to confirm").fill("DELETE")
            page.get_by_role("button", name="Permanently delete account").click()
            expect(page.get_by_role("heading", name="Account deleted")).to_be_visible()
            for table in ("owner", "auth_token", "recovery_code", "integration", "source_batch",
                          "ledger_entry", "account_snapshot", "weekly_report", "report_mail"):
                assert sql("select count(*) from " + table) == "0", table
            assert webhook(phone, origin, "live", live, body).status == 401
            print("PASS locked deletion, nine empty application tables and revoked webhook", flush=True)
            phone.dispose()
            browser.close()
    finally:
        if app and app.poll() is None:
            app.terminate()
            app.wait(timeout=10)
        if (data / "postmaster.pid").exists():
            stop_db()


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    for flag in ("pg", "java", "jar", "chrome", "scratch"):
        parser.add_argument("--" + flag, type=lambda p: Path(p).resolve(strict=True), required=True)
    args = parser.parse_args()
    with tempfile.TemporaryDirectory(dir=args.scratch) as folder:
        drill(args, Path(folder))
