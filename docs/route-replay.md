# Replaying RF route lookups

[OnePlus 15 report and follow-up](https://github.com/jason5545/rfcard-studio/pull/1#issuecomment-7913023445), 2026-12-21.
The 43405 report contains five RF allocation assertions in 144 seconds. The later run with
Android 1.4.14-beta.1 had no spontaneous restart in 30 minutes. Neither B41 case was confirmed
in that run. A crash mask does not identify the selected row, carrier count, PCell or RX layers.
The interpretation of the high word as n78 is a hypothesis.

## What the replay measures

RouteReplay reads the serialized RES. For each LTE and EN-DC table it groups the indices
of every equal key by linear enumeration, then checks which of those indices a lower-bound
search followed by a scan of equal keys actually visits. It repeats this with four key lengths.
A fifth model finds the equal-band interval first and then searches with the full key
inside it. The replay implements the same key hypothesis separately from the sorter.
It never selects a fallback based on the input order or sorts the input before measuring. Stock and added rows both participate.

The RRC cross-check uses the generator's signature definitions to identify advertised
records with candidate rows, including LTE UL CA. For EN-DC it also compares both
bandwidth classes. The report lists unmatched rows separately and includes the other
NR bands and multi-NR variants present for the LTE sets in the report. A row can match multiple records.
A missing signature match is not counted as a search failure. The carrier scenarios show
only matched rows with the specified component order, downlink classes and sufficient
bandwidth. They leave the NR width unspecified. No inference from signal strength, timing,
or RF hardware is made. A miss means an existing row is unreachable under a particular
search hypothesis. It cannot identify which comparator the modem uses or prove a crash.

For 0305 with the built-in pack, the 60 CPH2747 17.0.1.201 cards reproduce both the
17.0.1.203 report's RES and the beta hash reported by the tester. The comparison restores
the old row order after checking row multiplicities, then compares the entire decompressed
RES byte for byte. The RRC, resource lists, mappings, descriptors and NR-CA tables are
unchanged. There are 1,196 LTE, 631 EN-DC and 1,690 NR-CA records.

| Search key, each row includes the preceding fields | 7fcc9b51 misses / 1,849 | 7f1ad11f misses / 1,849 |
|---|---:|---:|
| NR count for EN-DC, then band tuple | 0 | 0 |
| LTE UL count and UL classes, then DL classes for both | 738 | 0 |
| RX layer counts | 844 | 0 |
| DL and UL bandwidths | 862 | 0 |

The two-stage search misses 887 rows before and none after. For B3A+B41C+n78A in
both PCell directions it misses four of six, versus six of six in the full-table search.
It finds the B41C+n78A row even in the shorter reconstruction below. These differences
matter when interpreting crash masks.

Separately, all five searches visit every one of 157,068 stock LTE and EN-DC rows
on 60 CPH2747, 43 OnePlus 13, 20 PLR110 and 10 PYB110 cards. This constrains plausible
key orders but does not establish the firmware algorithm. Bandwidth is a tie breaker
for variants combined from different cards. As a negative control the EN-DC key gives
3,988 adjacent inversions over 57,885 stock NR-CA rows. NR-CA keeps its own serving-row search.

The four card sets produced 5,949 single-donor and merged checks without the external
pack. 5,456 builds were accepted and 493 had nothing to add. None failed. With the pack,
the OnePlus 13 comparison on 0542 also preserved the complete RES apart from row order
(767 LTE, 530 EN-DC, 1,998 NR-CA).

| Candidate request, LTE PCell first | Full-key misses / RRC-matched rows before | After |
|---|---:|---:|
| B28 10 MHz + B38 20 MHz | 2 / 2 | 0 / 2 |
| B7 15 MHz + B28 10 MHz + n78A | 1 / 1 | 0 / 1 |
| B3 20 MHz + B41 20 MHz + n78A | 0 / 2 | 0 / 2 |
| B3 20 MHz + B41C (20 + 20 MHz) + n78A | 3 / 3 | 0 / 3 |
| B41C (20 + 20 MHz) + n78A | 0 / 1 | 0 / 1 |

For B3 and B41 the reverse PCell choice gives the same counts. Two B41 cells at
EARFCNs 40540 and 40738 were reported. The network need not have configured both.
The single-carrier case is an important counterexample to treating every B41 mask as a miss.

## Why pruning can move a failure

In field 100 the four B41+n78 rows in 7fcc9b51 are A/4RX, C/4RX, D/4RX, A/2RX.
A local reconstruction of the separate PLL + strict path experiment gave the same
648 / 317 / 912 record counts reported with the pack off. With the pack on, the same
four variants were in the same order in a shorter table. The original experimental
RES was not attached, so the reconstruction cannot be verified byte for byte.

For a B41C+n78A lookup, zero-based indices, the full-key model gives these probes.

| Table | Probes | Result |
|---|---|---|
| 7fcc9b51, 108 rows | 54, 81, 95, 88, 92, 90, 91 | Finds 92 |
| Local strict reconstruction, 84 rows | 42, 63, 74, 69, 72, 73 | Skips 70, lands at 73 |
| 7f1ad11f, 108 rows | 54, 81, 95, 88, 92, 94, 93 | Finds 93 |

RouteOrderTest reproduces this with synthetic padding. A sorted run keeps both A rows
before C and D regardless of how many other rows surround it. No PLL or path exclusion
was added. The generator preserves original rows in their relative order. A table whose
stock rows already disagree with the finer order keeps band order. The independent
card-set check reports such misses instead of hiding them.

## Running locally

No phone is needed. The tests do not write a card. Use absolute paths. Each variable
enables a separate test and may be used alone. RFCARD_REPLAY_RES accepts one or more
EFS RES files or report ZIPs separated by the system path separator. Only the RES
entry is read. RFCARD_LAYOUT accepts comma-separated firmware folders.

```sh
RFCARD_REPLAY_RES="/path/report.zip:/path/0305_0_res.dat" \
RFCARD_REPLAY="/path/to/cards" RFCARD_REPLAY_BASE=0305 \
RFCARD_LAYOUT="/path/to/cards,/path/to/other/cards" \
./gradlew :core:test --tests '*RouteReplayTest*' --rerun --info
```

The comparison runs Find combos with all donors, no RFFE scan, all four options on,
and the built-in pack when compatible. It produces both orders from the same donor
ranking. The report includes table/row indices and RRC references, all zero-based.
For a full per-donor and merged check use `tools/verify-cards.sh /path/to/cards --parity none`.
Historical Python byte comparisons use band-only order. Tests with those fixtures also
compare current outputs after accounting for row order.
