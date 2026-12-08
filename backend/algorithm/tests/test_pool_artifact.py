import json
from pathlib import Path
from tempfile import TemporaryDirectory
from unittest import TestCase
from unittest.mock import patch

from app.inference.artifacts import InferenceError, digest_file
from app.inference.pool_artifacts import PoolArtifactStore, assemble_pool, build_pool
from app.inference.rolling_artifacts import VersionedArtifactStore


class PoolArtifactTest(TestCase):
    def test_pool_is_order_independent_and_rejects_duplicate_stocks(self):
        parent={"checkpointHash":"b"*64,"instruments":["SH600030","SH600276","SZ000002"]}
        def summary(report, *_):
            return {"instrumentId":report["instrumentId"]}
        first=b'{"instrumentId":"SH601633"}'
        second=b'{"instrumentId":"SZ002304"}'
        with patch("app.inference.pool_artifacts.summarize",side_effect=summary):
            left=assemble_pool("parent","a"*64,parent,[first,second])
            right=assemble_pool("parent","a"*64,parent,[second,first])
            self.assertEqual(left,right)
            self.assertEqual(left["instruments"],["SH601633","SZ002304"])
            self.assertEqual(left["checkpointHash"],parent["checkpointHash"])
            with self.assertRaises(ValueError):
                assemble_pool("parent","a"*64,parent,[first,first])

class PoolArtifactStorageTest(TestCase):
    PARENT = "transformer-s3-2023-seed43"
    PARENT_HASH = "a" * 64
    STOCKS = ("SH601633", "SZ002304")

    def setUp(self):
        directory = TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.root = Path(directory.name)
        self.parent = {
            "checkpointHash": "b" * 64, "instruments": ["SH600030"],
            "trainingCutoff": "2023-12-31", "targetDefinition": "target",
        }
        self.checkpoint = object()
        parent_loader = patch.object(VersionedArtifactStore, "load",
                                     return_value=(self.parent, self.checkpoint, None, None))
        parent_loader.start()
        self.addCleanup(parent_loader.stop)
        self.files = [self.write_evidence(stock) for stock in self.STOCKS]

    def write_evidence(self, stock):
        report = dict(schemaVersion=1, instrumentId=stock, artifactId=self.PARENT,
                      manifestHash=self.PARENT_HASH, checkpointHash=self.parent["checkpointHash"],
                      targetDefinition=self.parent["targetDefinition"], sourceFileSha256="c" * 64,
                      sourcePayloadHash="d" * 64,
                      requestedPeriod={"from": "2025-01-02", "through": "2025-01-09"},
                      scores={"windows": 1, "mae": 0.01, "baselineMae": 0.02, "directionAccuracy": 1.0},
                      samples=[dict(origin="2025-01-02", targetDates=["2025-01-03", "2025-01-06",
                           "2025-01-07", "2025-01-08", "2025-01-09"], actual=[1.02]*5, predicted=[1.01]*5)])
        path = self.root / f"{stock}.json"
        path.write_text(json.dumps(report), encoding="utf-8")
        return path

    def test_build_replay_and_load_bind_each_stock_to_original_checkpoint(self):
        identity = build_pool(self.root, self.files)
        self.assertEqual(build_pool(self.root, self.files[::-1]), identity)
        manifest, checkpoint, _, _ = PoolArtifactStore(self.root).load(*identity)
        self.assertEqual(manifest["instruments"], list(self.STOCKS))
        self.assertIs(checkpoint, self.checkpoint)
        self.assertEqual(manifest["checkpointHash"], self.parent["checkpointHash"])
        self.assertEqual([entry["evidenceHash"] for entry in manifest["pool"]["stocks"]],
                         [digest_file(file) for file in self.files])

    def test_pool_load_rejects_bad_hash_and_modified_evidence(self):
        artifact_id, manifest_hash = build_pool(self.root, self.files)
        store = PoolArtifactStore(self.root)
        with self.assertRaisesRegex(InferenceError, "MODEL_REQUEST_INVALID"):
            store.load(artifact_id, "not-a-hash")
        with self.assertRaisesRegex(InferenceError, "MODEL_MANIFEST_HASH_MISMATCH"):
            store.load(artifact_id, "0" * 64)
        evidence = self.root / artifact_id / self.files[0].name
        # Whitespace alone changes the evidence digest without changing its metric values.
        evidence.write_bytes(evidence.read_bytes() + b" ")
        with self.assertRaisesRegex(InferenceError, "MODEL_MANIFEST_INVALID"):
            store.load(artifact_id, manifest_hash)

    def test_self_hash_does_not_make_a_modified_manifest_valid(self):
        artifact_id, _ = build_pool(self.root, self.files)
        path = self.root / artifact_id / "manifest.json"
        manifest = json.loads(path.read_bytes())
        manifest["checkpointHash"] = "e" * 64
        path.write_text(json.dumps(manifest), encoding="utf-8")
        with self.assertRaisesRegex(InferenceError, "MODEL_MANIFEST_INVALID"):
            PoolArtifactStore(self.root).load(artifact_id, digest_file(path))

    def test_build_rejects_cross_model_or_oversized_evidence_before_publish(self):
        mismatched = self.files[1]
        report = json.loads(mismatched.read_bytes())
        report["manifestHash"] = "0" * 64
        mismatched.write_text(json.dumps(report), encoding="utf-8")
        with self.assertRaisesRegex(ValueError, "does not match the parent model"):
            build_pool(self.root, self.files)
        with patch("app.inference.pool_artifacts.POOL_LIMIT", 10):
            with self.assertRaisesRegex(ValueError, "Pool evidence too large"):
                build_pool(self.root, self.files)
        self.assertEqual(list(self.root.glob("transformer-s3-pool-*")), [])
