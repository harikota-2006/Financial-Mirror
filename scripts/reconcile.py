"""Reconcile rendered simulation totals and all category routes using exact decimals."""
from decimal import Decimal
from urllib.parse import parse_qs, urlsplit, urlencode
from urllib.request import urlopen
import html5lib

ORIGIN = "http://127.0.0.1:8080"


def read(path):
    assert path.startswith("/simulation")
    with urlopen(ORIGIN + path, timeout=10) as response:
        return html5lib.HTMLParser(strict=True, namespaceHTMLElements=False).parse(response.read())


def money(node):
    return Decimal(node.text.replace("₹", "").replace(",", ""))


def check(period, account):
    query = {"period": period, "account": account, "sort": "amount-desc"}
    if period == "custom":
        query.update({"from": "2026-12-01", "to": "2026-12-13"})
    doc = read("/simulation?" + urlencode(query))
    legend = doc.findall(".//ul[@class='legend']/li/a")
    assert len(legend) == 12
    expected = money(doc.findall(".//article[@class='metric']/strong")[1])
    assert expected == sum(money(a.find("strong")) for a in legend)
    count = 0
    for link in legend:
        title = link.find("span").text
        route = link.get("href")
        amounts = []
        while route:
            filters = parse_qs(urlsplit(route).query, keep_blank_values=True)
            for name, value in query.items():
                assert filters[name] == [value]
            page = read(route)
            section = page.find(".//section[@id='transactions']")
            assert section.find(".//h2").text == title
            for row in section.findall(".//tbody/tr"):
                cells = row.findall("td")
                assert not account or cells[2].text == account
                assert cells[3].find("span").text == title
                amounts.append(money(cells[4]))
            route = next((a.get("href") for a in section.findall(".//nav/a") if a.text == "Next"), None)
        assert sorted(amounts, reverse=True) == amounts
        assert sum(amounts) == money(link.find("strong")), (period, title)
        count += 1
    return count


if __name__ == "__main__":
    print("Reconciled", sum(check(period, account)
          for period in ("week", "past", "month", "year", "custom")
          for account in ("", "Sample checking •0421", "Sample wallet")), "category drill-downs")
