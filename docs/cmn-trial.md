# Android CMN synthesis trial

Build with JDK 25 and `./gradlew -PltePairTrial=true :app:assembleRelease`. Normal builds leave both experimental
options off. The trial defaults both on, respects stored preferences and only attempts synthesis when LTE band
pairs are enabled. Selecting a single donor never triggers synthesis. The original write confirmation still applies.

The second pass follows [the Python study at d10e831](https://github.com/jason5545/qcom-rfcard-efs-override/blob/d10e831/docs/cmn-synthesis.md).
It runs after the existing LTE, EN-DC and NR-CA steps, reuses existing resources when possible, and uses the
phone's route ordering. It skips unsupported layouts and unrecognized route flags. It never selects a route
by relaxing a switch check. The diagnostic alternatives with unused paths are not a separate selection mode.
New rows are checked against the final RRC records. The preview and source list show this pass separately.

With the reference OnePlus 13 firmware and the internal 5G pack, 0542 moves from 779 to 785 LTE records in
offline tests. Six extra rows replay on the simulated table. These checks do not measure RF performance,
stability or cold boot behavior. B3+B38 4+4 remains unresolved.

Run `RFCARD_VERIFY_LTE_PAIRS=1 RFCARD_VERIFY_CMN=1 tools/verify-cards.sh RF_DIR --parity none` to check a firmware.
For a byte comparison with the Python checkout, replace `none` with a base ID, e.g. `0542`. The parity test uses
the historical band-only sort. Set `RFCARD_REPLAY` to the card directory and `RFCARD_REPLAY_BASE` to 0542 or
0305 and run `./gradlew :core:test --tests '*LtePairPlannerTest*' --rerun` to exercise production ordering too.

## EN-DC expansion in lab.4

The experimental build enables the second EN-DC pass by default when experimental LTE pairs, CMN synthesis
and EN-DC are all enabled. Turning off just this pass keeps the lab.3 configuration. The release default
stays off. No write takes place during generation or installation.

The pass corresponds to the [combined Python replay at 80826db](https://github.com/jason5545/qcom-rfcard-efs-override/blob/80826db/docs/endc-replay.md).
It extends the candidate pool from the completed LTE routes and the single-band CMN catalog. Only stock data
supplies pairing and switch evidence. The normal translator cache is never reused or updated by this pass.
Restrictions on the built-in 5G pack include band sets newly supplied by the phone's own donors.

The 0542 reference with the pack adds 100 records to 530. The preview separates the 50 records whose
041d requests have an EN-DC precedent, 21 with another stock mode and 29 with only a matching peer.
The last group requires a matching device type, revision, bus and assigned USID on a phone donor.
Those are configuration checks. None of these additions has been tested on air.

Run the real-card tests above with the same variables. For the full firmware audit use all three
variables together with `--parity none` (production ordering):

```sh
RFCARD_VERIFY_LTE_PAIRS=1 RFCARD_VERIFY_CMN=1 RFCARD_VERIFY_ENDC_TRIAL=1 tools/verify-cards.sh RF_DIR --parity none
```

For the second pass, use `tools/verify/endc_reference.py RF_DIR PYTHON_BUILD [--pack data/myron-5g.txt]`
with Python 3.12 and the matching all-target LTE trial build. Use 37 ranked donors with the pack for 0542
or 55 ranked donors without the pack for 0305. The Kotlin test compares the entire band-sorted RES hash
and a second digest for production ordering. The latter includes every record's fitted band groups,
property, field, flags, descriptors, expanded resource values, source and evidence category.
It retains repeated display names. The ordinary parity script covers the earlier LTE and CMN passes.
