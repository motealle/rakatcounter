"""Aggregate numeric session timelines (no text, no media) into a plain-text report for tuning detection."""
import collections
import json
import sys

POSES = ("takbir", "stand", "bow", "qunut", "sajda", "sit")
STAGES = ("stand", "bow", "rise", "sajda1", "sit", "sajda2")


def analyze(rows):
    sessions = [r for r in rows if r.get("kind") == "timeline"]
    out = [f"# Timeline analysis · {len(sessions)} session(s)", ""]
    if not sessions:
        return "\n".join(out + ["No timeline data yet."])
    by_version = collections.defaultdict(list)
    for s in sessions:
        by_version[s.get("version", "?")].append(s)
    for version, group in sorted(by_version.items()):
        frames = usable = empty = covered = unstable = disagree = 0
        pose_seen = collections.Counter()
        sit_features = []
        stand_features = []
        for s in group:
            h = s.get("health") or [0] * 6
            frames += h[0]; usable += h[1]; empty += h[2]; covered += h[3]; unstable += h[4]; disagree += h[5]
            for row in s.get("vis", []):
                pose_seen[POSES[row[1]] if row[1] < len(POSES) else "?"] += 1
                if row[1] == 5:
                    sit_features.append(row)
                if row[1] == 1:
                    stand_features.append(row)
        fused = collections.Counter(STAGES[r[1]] for s in group for r in s.get("fus", []) if r[1] < len(STAGES))
        completed = sum(s.get("finished", False) for s in group)
        out += [f"## Version {version}", f"- sessions: {len(group)} (finished: {completed})",
                f"- frames: {frames}; usable {usable / max(frames, 1):.0%}; empty(ceiling) {empty / max(usable, 1):.0%}; "
                f"covered {covered / max(usable, 1):.0%}; no-result {unstable / max(frames, 1):.0%}",
                f"- fused stage changes: {dict(fused)}",
                f"- visual pose changes: {dict(pose_seen)}",
                f"- fused vs counting-engine disagreements: {disagree}"]
        # features are percentages: [t, pose, conf, cover, bottom, center, tip, luma, extent, motion, empty]
        for label, feats in (("sit", sit_features), ("stand", stand_features)):
            if feats:
                avg = lambda i: sum(f[i] for f in feats) / len(feats)
                out.append(f"- mean {label} features: cover {avg(3):.0f}% bottom {avg(4):.0f}% center {avg(5):.0f}% "
                           f"luma {avg(7):.0f}% extent {avg(8):.0f}% (n={len(feats)})")
        # a sit that follows no sajda in the fused sequence is suspicious
        missing = sum(1 for s in group if s.get("completed", 0) > 0 and not any(r[1] == 4 for r in s.get("fus", [])))
        out.append(f"- completed sessions where fused estimate never showed 'sit': {missing}")
        out.append("")
    return "\n".join(out)


if __name__ == "__main__":
    data = [json.loads(line) for line in open(sys.argv[1], encoding="utf-8") if line.strip()]
    print(analyze(data))
