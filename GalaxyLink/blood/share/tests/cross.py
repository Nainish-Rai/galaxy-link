"""Transfers between the Blood and Swift versions over pipes, compared byte for byte.
Usage: cross.py BLOOD_PEER SWIFT_PEER [--bench]"""
import hashlib, os, pathlib, resource, subprocess, sys, tempfile, time

blood, swift = sys.argv[1:3]
bench = "--bench" in sys.argv


def run(a, b, medium, from_a, from_b, root):
    """a and b are binaries. Returns what each saved, and the seconds taken."""
    dirs = [root / "A", root / "B"]
    for d in dirs:
        d.mkdir(parents=True, exist_ok=True)
    r1, w1 = os.pipe()
    r2, w2 = os.pipe()
    start = time.time()
    p = [subprocess.Popen([a, dirs[0], medium, str(len(from_b)), *map(str, from_a)], stdin=r2, stdout=w1, stderr=subprocess.PIPE, text=True),
         subprocess.Popen([b, dirs[1], medium, str(len(from_a)), *map(str, from_b)], stdin=r1, stdout=w2, stderr=subprocess.PIPE, text=True)]
    # Our own copies stay open, so that the first to finish does not cut the other off.
    out = []
    for q in p:
        _, err = q.communicate(timeout=300)
        out.append([pathlib.Path(x) for x in err.splitlines()])
        # 4: the other side finished first and closed the pipe.
        assert q.returncode == 0, (q.args[0], q.returncode, err)
    took = time.time() - start
    for f in (r1, w1, r2, w2):
        os.close(f)
    return out, took


def plain(path):
    return pathlib.Path(str(path).removeprefix("d:")).read_bytes()


with tempfile.TemporaryDirectory(prefix="glcross") as tmp:
    tmp = pathlib.Path(tmp).resolve()
    src = tmp / "src"
    src.mkdir()
    names = {"empty.txt": b"", "one.bin": b"\0", "chunk.bin": os.urandom(32768), "ble.bin": os.urandom(4096), "off.bin": os.urandom(32769),
             "Cafe\u0301 – ◇ \"q\" <&>.txt": os.urandom(100_003), "two's %.tar.gz": os.urandom(250_000)}
    for n, d in names.items():
        (src / n).write_bytes(d)
    files = [src / n for n in names]
    files.append("d:" + str(src / "one.bin"))
    count = 0
    if not bench:
        for medium in ("wifi", "bluetooth", "mobile"):
            for label, a, b in (("Blood and Swift", blood, swift), ("Blood and Blood", blood, blood), ("Swift and Swift", swift, swift)):
                (sa, sb), _ = run(a, b, medium, files, files[::-1], tmp / medium / label)
                for sent, saved in ((files, sb), (files[::-1], sa)):
                    assert len(sent) == len(saved), (len(sent), len(saved))
                    for x, y in zip(sent, saved):
                        assert plain(x) == y.read_bytes(), (x, y)
                        assert subprocess.run(["xattr", "-p", "com.apple.quarantine", y], capture_output=True).returncode == 0
                        count += 1
                assert not [p for p in os.listdir(sa[0].parent) if p.startswith(".")]
                # Listed by the folder, so both sides are spelled by the same code.
                saved = [sorted(os.listdir(x[0].parent)) for x in (sa, sb)]
                reference = saved if label == "Blood and Swift" else reference
                assert saved == reference, (label, saved, reference)
            print(medium, "both ways, bytes, names and quarantine match")
        print(count, "files compared")
    else:
        big = src / "big.bin"
        big.write_bytes(os.urandom(200_000_000))
        want = hashlib.sha256(big.read_bytes()).digest()
        for medium in ("wifi", "bluetooth"):
            f = big
            if medium == "bluetooth":
                f = src / "small.bin"
                f.write_bytes(big.read_bytes()[:40_000_000])
            rows = {}
            for turn in range(3):
                for label, a, b in (("Swift to Swift", swift, swift), ("Blood to Blood", blood, blood), ("Blood to Swift", blood, swift), ("Swift to Blood", swift, blood)):
                    before = resource.getrusage(resource.RUSAGE_CHILDREN)
                    (_, saved), took = run(a, b, medium, [f], [], tmp / f"bench {medium} {label} {turn}")
                    after = resource.getrusage(resource.RUSAGE_CHILDREN)
                    assert saved[0].read_bytes() == f.read_bytes()
                    saved[0].unlink()
                    cpu = after.ru_utime + after.ru_stime - before.ru_utime - before.ru_stime
                    rows.setdefault(label, []).append((f.stat().st_size / 1e6 / took, cpu))
            for label, r in rows.items():
                r.sort()
                print(f"{medium:9} {label}: {r[1][0]:.0f} MB/s median of {[round(x[0]) for x in r]}, {sorted(x[1] for x in r)[1]:.2f} s CPU")
