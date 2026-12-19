"""Opt-in inference scope. Never change the signed training population."""
import hashlib
import os
import re
from pathlib import Path
from copy import copy

ID = 'transformer-s3-pool-e8f6309d204bfa15'
HASH = '148e2551823e686e917761512dba6214e776cd6ecbd8fd5e3039f3960773a79a'


def universe():
    expected = os.getenv('GENERAL_A_SHARE_SHA256')
    if not expected:
        return frozenset()
    raw = Path('/app/general-universe.txt').read_bytes()
    if hashlib.sha256(raw).hexdigest() != expected:
        raise ValueError('general universe digest mismatch')
    return frozenset(raw.decode('ascii').splitlines())


def eligible(artifact, digest, stocks, stock):
    return (artifact == ID and digest == HASH and stock in stocks
            and bool(re.fullmatch(r'SH60[0-9]{4}|SH68[0-9]{4}|SZ00[0-9]{4}|SZ30[0-9]{4}', stock)))


def predict(engine, artifact, digest, window):
    stock = window['instrumentId']
    if artifact != ID or digest != HASH or not eligible(artifact, digest, universe(), stock):
        return engine.validate(artifact, digest, window)
    data, model, mean, std = engine.store.load(artifact, digest)
    if stock in data['instruments']:
        return engine.validate(artifact, digest, window)

    class BoundInput:
        def load(self, name, sha):
            if (name, sha) != (artifact, digest):
                raise ValueError('model mismatch')
            return dict(data, instruments=[*data['instruments'], stock]), model, mean, std

    scoped = copy(engine)
    scoped.store = BoundInput()
    result = scoped.validate(artifact, digest, window)
    result['experimentalGeneral'] = True
    return result