"""One child per collector; caller holds the existing collection semaphore."""
import atexit
from datetime import date
from multiprocessing import get_context
from .collector import run
from .providers import BaostockProvider


MAX_REQUESTS = 256


def eligible(body):
    try:
        return body.provider == "baostock" and 0 <= (
            date.fromisoformat(body.end) - date.fromisoformat(body.start)
        ).days <= 7
    except ValueError:
        return False


class Calendar:
    fields = ("calendar_date", "is_trading_day")
    error_code = "0"

    def __init__(self, rows):
        self.rows = iter(rows)

    def next(self):
        self.row = next(self.rows, None)
        return self.row is not None

    def get_row_data(self):
        return self.row


class Session:
    def __init__(self, sdk):
        self.sdk = sdk
        self.calendars = {}
        self.login_result = None

    def query_trade_dates(self, *, start_date, end_date):
        key = (start_date, end_date)
        if key not in self.calendars:
            result = self.sdk.query_trade_dates(start_date=start_date, end_date=end_date)
            if str(result.error_code) != "0" or list(result.fields) != list(Calendar.fields):
                return result
            rows = []
            while result.next():
                rows.append(tuple(result.get_row_data()))
            if str(result.error_code) != "0":
                return result
            # Provider validates dates before the next request; any failure retires the child.
            self.calendars[key] = tuple(rows)
        return Calendar(self.calendars[key])

    def login(self):
        if self.login_result is None:
            result = self.sdk.login()
            if str(result.error_code) == "0":
                self.login_result = result
            return result
        return self.login_result

    def logout(self):
        # The provider ends a single request. The child owns the login.
        pass

    def close(self):
        if self.login_result is not None:
            self.login_result = None
            self.sdk.logout()

    def __getattr__(self, name):
        return getattr(self.sdk, name)


def serve(conn):
    import baostock
    session = Session(baostock)
    provider = BaostockProvider(session)
    try:
        for _ in range(MAX_REQUESTS):
            if not conn.poll(45):
                break
            req = conn.recv()
            result = run(req["operationId"], provider, req["instrumentId"], req["start"], req["end"])
            conn.send(result)
            if result["state"] != "AVAILABLE":
                break
    except EOFError:
        pass
    finally:
        conn.close()
        session.close()


class WarmWorker:
    def __init__(self):
        self.conn = self.process = None
        self.count = 0

    def stop(self, graceful=False):
        if self.conn is not None:
            self.conn.close()
            self.conn = None
        if self.process is not None:
            if graceful:
                self.process.join(0.4)
            if self.process.is_alive():
                self.process.kill()
            self.process.join(1)
            self.process = None
        self.count = 0

    def collect(self, req):
        failure = "SOURCE_UNAVAILABLE"
        try:
            if self.process is None or not self.process.is_alive():
                self.stop()
                ctx = get_context("spawn")
                self.conn, child = ctx.Pipe()
                process = ctx.Process(target=serve, args=(child,), daemon=True)
                try:
                    process.start()
                    self.process = process
                finally:
                    child.close()
            self.conn.send(req)
            if self.conn.poll(25):
                result = self.conn.recv()
                if result.get("operationId") == req["operationId"]:
                    self.count += 1
                    if result["state"] != "AVAILABLE" or self.count >= MAX_REQUESTS:
                        self.stop(graceful=True)
                    return result
            else:
                failure = "SOURCE_TIMEOUT"
        except (OSError, EOFError):
            pass
        self.stop()
        return dict(operationId=req["operationId"], state=failure, candidate=None,
                    errorCode=failure, retryAt=None)


worker = WarmWorker()
atexit.register(worker.stop)
