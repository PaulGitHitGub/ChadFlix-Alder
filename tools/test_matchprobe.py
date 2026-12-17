import subprocess
import sys
import tempfile
import unittest
from pathlib import Path


def row(movie, *copies):
    ms, fps, height = max((c for c in copies if c[0]), key=lambda x: x[2], default=(0, 0, 0))
    sig = ",".join(f"{d}:{r}:{h}" for d, r, h in copies) or "-"
    return (f"MATCHPROBE id={movie} seen={len(copies)} read={len(copies)} ms={ms} "
            f"fpsMilli={fps} height={height} seconds=1.000 errors=- sig={sig}\n")


class Compare(unittest.TestCase):
    def compare(self, host, guest):
        with tempfile.TemporaryDirectory() as folder:
            files = [Path(folder, "host"), Path(folder, "guest")]
            for path, text in zip(files, (host, guest)):
                path.write_text(text, encoding="utf-8")
            return subprocess.run([sys.executable, Path(__file__).with_name("matchprobe-compare.py"), *files],
                                  capture_output=True, text=True, timeout=5)

    def test_rates_boundaries_guest_fallback_and_missing_rows(self):
        host = "".join(row(i, (70000, 23976, 1080)) for i in range(1, 6))
        guest = ("INSTRUMENTATION_STATUS: stream=" +
                 row(1, (70000, 25000, 2160), (69000, 23976, 720)) +
                 row(2, (71000, 23976, 720)) + row(3, (71001, 23976, 1080)) +
                 row(4, (70000, 24000, 720)) + row(6) + "INSTRUMENTATION_CODE: -1\n")
        result = self.compare(host, guest)
        self.assertEqual(result.returncode, 0)
        self.assertEqual(result.stdout.splitlines(), [
            "id=1 match=yes offsetMs=-1000 only45=no", "id=2 match=yes offsetMs=+1000 only45=no",
            "id=3 match=no offsetMs=+1001 reason=length", "id=4 match=no offsetMs=+0 reason=rate",
            "id=5 match=no offsetMs=- reason=missing", "id=6 match=no offsetMs=- reason=missing",
            "matches=2 onlyRows4to5=0 titles=6"])

    def test_fourth_and_fifth_keep_failed_slots_and_exclude_an_earlier_match(self):
        hit, better, miss, failed = (70000, 23976, 720), (70008, 23976, 1080), (70000, 25000, 720), (0, 0, 0)
        host = "".join(row(i, hit) for i in range(1, 4))
        guest = (row(1, failed, miss, miss, hit) + row(2, miss, failed, miss, miss, better)
                 + row(3, failed, hit, miss, better))
        result = self.compare(host, guest)
        self.assertEqual(result.returncode, 0)
        self.assertEqual(result.stdout.splitlines(), [
            "id=1 match=yes offsetMs=+0 only45=yes", "id=2 match=yes offsetMs=+8 only45=yes",
            "id=3 match=yes offsetMs=+8 only45=no", "matches=3 onlyRows4to5=2 titles=3"])

    def test_reject_invalid_and_duplicate_rows_without_echo(self):
        valid = row(12, (70000, 23976, 720))
        for bad in ("", valid + valid, valid.replace("sig=", "sig=private"), valid.replace("ms=7", "ms=8"),
                    valid.replace("read=1", "read=0"), valid.replace("sig=7", "sig=0:0:1,7"), row(1, *((1, 1, 1),) * 6)):
            result = self.compare(valid, bad)
            self.assertNotEqual(result.returncode, 0)
            self.assertEqual(result.stdout, "")
            self.assertEqual(result.stderr.strip(), "Missing, duplicate or invalid probe data")


if __name__ == "__main__":
    unittest.main()
