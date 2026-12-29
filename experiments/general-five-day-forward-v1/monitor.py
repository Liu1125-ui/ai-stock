"""Read-only operational progress monitor with admin Basic Auth (no model scores)."""
from __future__ import annotations

import argparse
import base64
import html
import json
import os
import secrets
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

import fwlib as F


def render_html(progress: dict) -> str:
    c = progress.get("counts", {})
    pct = progress.get("progressPct", {})
    th = progress.get("thresholds", {})
    fv = progress.get("frozenVersions", {})
    missing = progress.get("latestSkippedReasons", {}) or {}
    missing_text = "；".join(f"{k}×{v}" for k, v in sorted(missing.items())) or "无"
    rows = [
        ("实验版本", progress.get("experimentVersion")),
        ("运行健康", progress.get("health")),
        ("最后成功时间", progress.get("lastSuccessAt") or progress.get("generatedAt")),
        ("更新时间", progress.get("generatedAt")),
        ("最新交易日", progress.get("asOf")),
        ("冻结版本(区间)", fv.get("interval80")),
        ("冻结版本(概率)", fv.get("upProbability")),
        ("冻结版本(排序)", fv.get("relativeStrength")),
        ("最新有效股票数", progress.get("latestValidStocks")),
        ("最新缺失原因", missing_text),
        ("预测记录数", c.get("forecastRecords")),
        ("覆盖股票数", c.get("distinctStocksWithForecast")),
        ("不同交易日起点（日期数）", f"{c.get('uniqueTradingOrigins', 0)} / {th.get('uniqueTradingOriginsMin', 250)} ({pct.get('uniqueTradingOrigins', 0)}%)"),
        ("日频窗口", f"{c.get('dailyWindows', 0)} / {th.get('dailyWindowsMin', 1000)} ({pct.get('dailyWindows', 0)}%)"),
        ("周频Transformer窗口", f"{c.get('weeklyTransformerWindows', 0)} / {th.get('weeklyTransformerWindowsMin', 600)} ({pct.get('weeklyTransformerWindows', 0)}%)"),
        ("周频锚点日期数", c.get("weeklyAnchorDates")),
        ("已成熟标签", f"{c.get('validLabels', 0)} 有效 / {c.get('invalidLabels', 0)} 无效"),
        ("首次预测起点", progress.get("firstOrigin")),
        ("最近预测起点", progress.get("lastOrigin")),
        ("最近写入时间", progress.get("lastForecastAt")),
    ]
    trs = "".join(f"<tr><th>{html.escape(str(k))}</th><td>{html.escape(str(v))}</td></tr>" for k, v in rows)
    return f"""<!doctype html><html lang="zh-CN"><head><meta charset="utf-8">
<title>五日模型前向留档与独立验收监控</title>
<style>body{{font-family:system-ui,-apple-system,'Segoe UI',sans-serif;margin:32px;background:#f6f7f9;color:#1f2937}}
.card{{max-width:860px;background:#fff;border:1px solid #e5e7eb;border-radius:10px;padding:24px}}
h1{{font-size:20px;margin:0 0 16px}}table{{border-collapse:collapse;width:100%}}th,td{{padding:8px 10px;border-bottom:1px solid #eee;text-align:left;font-size:14px}}
th{{width:220px;color:#4b5563;font-weight:600}}.note{{margin-top:16px;font-size:12px;color:#6b7280}}</style></head>
<body><div class="card"><h1>沪深A股五日模型前向留档与独立验收 · 运营监控</h1>
<table>{trs}</table>
<p class="note">仅展示健康、进度、覆盖率与缺口，不展示任何模型分数或评价指标。管理员 Basic Auth 保护；普通用户拒绝访问。</p>
</div></body></html>"""


def write_monitor(progress_path: Path | None = None):
    progress_path = progress_path or (F.OUT / "monitor" / "progress.json")
    if not progress_path.exists():
        return
    progress = F.read_json(progress_path)
    F.write_text(progress_path.parent / "index.html", render_html(progress))


def _admin_expected():
    user = os.environ.get("FW_MONITOR_ADMIN_USER", "admin")
    pw = os.environ.get("FW_MONITOR_ADMIN_PASSWORD", "")
    return user, pw


class Handler(BaseHTTPRequestHandler):
    server_version = "ForwardMonitor/1.0"

    def _send(self, code, body: bytes, content_type="application/json; charset=utf-8", headers=None):
        self.send_response(code)
        self.send_header("Content-Type", content_type)
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Cache-Control", "no-store")
        for k, v in (headers or {}).items():
            self.send_header(k, v)
        self.end_headers()
        self.wfile.write(body)

    def _auth(self):
        header = self.headers.get("Authorization", "")
        if not header.startswith("Basic "):
            return None, "missing"
        try:
            raw = base64.b64decode(header.split(" ", 1)[1]).decode("utf-8")
            user, pw = raw.split(":", 1)
        except Exception:
            return None, "invalid"
        au, ap = _admin_expected()
        if not ap:
            return None, "not_configured"
        if secrets.compare_digest(user, au) and secrets.compare_digest(pw, ap):
            return "admin", "ok"
        return None, "forbidden"

    def do_GET(self):
        if self.path in ("/healthz", "/health"):
            body = b'{"status":"ok","service":"general-five-day-forward-v1"}'
            self._send(200, body)
            return
        if self.path in ("/", "/index.html", "/progress.json", "/api/progress"):
            role, why = self._auth()
            if role == "admin":
                if self.path == "/progress.json" or self.path == "/api/progress":
                    p = F.OUT / "monitor" / "progress.json"
                    self._send(200, p.read_bytes() if p.exists() else b"{}")
                else:
                    p = F.OUT / "monitor" / "index.html"
                    if not p.exists():
                        write_monitor()
                    self._send(200, p.read_bytes(), "text/html; charset=utf-8")
            elif why == "missing":
                self._send(401, b'{"error":"authentication_required"}', headers={"WWW-Authenticate": 'Basic realm="ForwardMonitor"'})
            elif why == "forbidden":
                self._send(403, b'{"error":"forbidden"}')
            else:
                self._send(503, b'{"error":"monitor_auth_not_configured"}')
            return
        self._send(404, b'{"error":"not_found"}')


def serve(host="127.0.0.1", port=8787):
    write_monitor()
    srv = ThreadingHTTPServer((host, port), Handler)
    print(f"monitor listening on http://{host}:{port}", flush=True)
    srv.serve_forever()


if __name__ == "__main__":
    ap = argparse.ArgumentParser()
    ap.add_argument("--serve", action="store_true")
    ap.add_argument("--host", default="127.0.0.1")
    ap.add_argument("--port", type=int, default=8787)
    ap.add_argument("--render-only", action="store_true")
    args = ap.parse_args()
    if args.serve:
        serve(args.host, args.port)
    else:
        write_monitor()
        print("rendered monitor/index.html")