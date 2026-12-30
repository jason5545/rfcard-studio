#!/usr/bin/env python3
"""Compare the lab EN-DC reference against a completed Python CMN trial merge, in memory only."""
import argparse
import hashlib
import json
import struct
import sys
from pathlib import Path


def reference(folder, build, pack):
    import res_endc_replay as study
    import res_endc as rf
    import res_twca_routes as routes
    from res_cmn_synthesis import build_inputs, experiment

    files = sorted(folder.glob("rf_config_*_0_0.mbn"))
    base, before, _, donors = build_inputs(files, build)
    raw, report = experiment(files, build)
    pool = study.pool_for("combined", rf.Card(before), rf.Card(raw), [], report, study.synthesis.Catalog(base))
    evidence = study.Evidence(base, files)

    def factory(stock, donor, cmn):
        translator = rf.EndcTranslator(stock, donor, cmn)
        study.add_candidates(translator, pool)
        return translator

    sources = [(routes.base_card_id(path), routes.read_card(path)["raw"]) for path in donors]
    if pack:
        used = {routes.base_card_id(base["path"])} | {name for name, _ in sources}
        sources.extend((name, v) for name, v in study.five_g_pack.read_pack(pack) if name not in used)
    start = rf.endc_count(raw)
    source = {}
    for name, donor in sources:
        if not rf.has_endc(donor):
            continue
        raw, detail = rf.add_endc(raw, base["raw"], donor, evidence.cmn, None, None, True, translator_factory=factory)
        for variants in detail["targets"].values():
            for entry in variants:
                f = entry["field"]
                row = rf.Card(raw).rows[f][entry["final_row"]]
                source[f, tuple(row)] = name

    card = rf.Card(raw)
    by_sig = {}
    for f in rf.ENDC_FIELDS:
        for row in card.rows.get(f, ()):
            sig = tuple(sorted(rf.descriptor_signature(c["descriptor"]) for c in card.components(row)))
            if (f, tuple(row)) in source:
                if sig in by_sig:
                    raise ValueError("ambiguous EN-DC descriptor")
                by_sig[sig] = f, row
    lines = []
    for groups, prop in study.records(raw)[start:]:
        sig = tuple(sorted(rf.bg_signature(bg) for bg in groups))
        f, row = by_sig[sig]
        parts = card.components(row)
        issues, _, same, peers = evidence.inspect(parts)
        if set(issues) - {"041d-device-profile"} or (issues and not peers):
            raise ValueError("reference includes a row outside the trial evidence")
        tier = "ENDC" if same else "PEER" if issues else "OTHER"
        data = b"".join(groups) + prop + struct.pack("<HH", f, row[-1])
        for comp in parts:
            data += comp["descriptor"] + b"".join(struct.pack("<18H", *v) for v in comp["resources"])
        lines.append("\t".join((source[f, tuple(row)], rf.record_expression(groups), tier, routes.sha(data))) + "\n")
    return {"endc": rf.endc_count(raw), "added": len(lines), "legacy": routes.sha(raw),
            "expanded": hashlib.sha256("".join(sorted(lines)).encode()).hexdigest()}


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("folder", type=Path)
    parser.add_argument("build", type=Path)
    parser.add_argument("--pack", type=Path)
    parser.add_argument("--tools", type=Path, default=Path.home() / "GitHub/qcom-rfcard-efs-override/tools")
    args = parser.parse_args()
    sys.path.insert(0, str(args.tools))
    print(json.dumps(reference(args.folder, args.build, args.pack)))
