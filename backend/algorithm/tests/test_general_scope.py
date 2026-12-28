from app.inference.general_scope import eligible, ID, HASH

def test_compound_scope():
    ids = {"SH600004", "HK00700"}
    assert eligible(ID,HASH,ids,"SH600004")
    assert not eligible(ID,HASH,ids,"HK00700")
    assert not eligible(ID,HASH,ids,"SH000001")
    assert not eligible(ID,"other",ids,"SH600004")
    assert not eligible("other",HASH,ids,"SH600004")
    assert not eligible(ID,HASH,set(),"SH600004")
    for bad in ("SH000001", "SZ399001", "SH510300", "BJ830799"):
        assert not eligible(ID,HASH,{bad},bad)


def test_only_bound_call_extends_scope(monkeypatch):
    from app.inference import general_scope as scope
    monkeypatch.setattr(scope, "universe", lambda: {"SH600004", "SH600036"})
    original = {"instruments": ["SH600036"]}

    class Store:
        def load(self, name, digest):
            return original, None, None, None

    class Engine:
        store = Store()

        def validate(self, name, digest, window):
            data, *_ = self.store.load(name, digest)
            assert window["instrumentId"] in data["instruments"]
            return {}

    engine = Engine()
    assert scope.predict(engine, ID, HASH, {"instrumentId": "SH600004"}) == {"experimentalGeneral": True}
    assert original == {"instruments": ["SH600036"]}
    assert isinstance(engine.store, Store)
    assert scope.predict(engine, ID, HASH, {"instrumentId": "SH600036"}) == {}


def test_default_disabled(monkeypatch):
    from app.inference.general_scope import universe
    monkeypatch.delenv("GENERAL_A_SHARE_SHA256", raising=False)
    assert not universe()