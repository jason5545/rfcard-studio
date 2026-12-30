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
