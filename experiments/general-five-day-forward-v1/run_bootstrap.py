"""P3 bootstrap entry: seed immutable histories/industry/index/calendar and bootstrap snapshot."""
import json
import time

import fwlib as F
import store as ST
import collector as COL


def main():
    t0 = time.time()
    store = ST.ForwardStore(F.OUT)
    report = COL.bootstrap_production(store)
    print(json.dumps(report, ensure_ascii=False, indent=2))
    # initialize ops monitor only (no scores)
    import pipeline as PL
    PL.update_progress(store, COL.BOOTSTRAP_AS_OF)
    print("bootstrap+progress elapsedSec", round(time.time() - t0, 2))


if __name__ == "__main__":
    main()