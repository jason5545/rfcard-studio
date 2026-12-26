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
Historical Python byte comparisons use band-only order and the original first-match rule.
The replay separates changes in ordering from additional single-carrier routes.

## NR-CA 同一組頻段內的路由順序

1.4.14 排了 LTE CA 和 EN-DC，NR-CA 仍把新增列放在同一組頻段的末端。
以一加 13 的 0542 為例，欄位 5.70 裡的 n78＋n1 先有原廠的單上行 n78C、雙上行 n78A，
其他卡再補進單上行 n78A。只看頻段時，三列都排對了。再看描述子，同一種上行配置卻被拆開了。

12 位元組格式的排序鍵依序是頻段、位移 3 的低兩位、上行頻寬等級、下行頻寬等級、接收層數。
每欄先比完所有載波，再比下一欄。只在比較時取低兩位，寫入時保留完整的描述子。
省略上行頻寬等級時，內建來源卡有 35 處逆序，例如 n78 下行 D、上行 A 排在下行 C、上行 C 前面。
頻寬數值不拿來打破平手，原廠 0682 有 200 MHz 排在 190 MHz 前面的例子。
同鍵保留原有順序。10 位元組格式仍按頻段排序。若原廠表與上述順序不符，也只按頻段插入。

### 用一加 15R 原廠卡區分兩種排序

PLR110 的 0602、0603、0604 在欄位 5.74 都有這兩列 n66＋n2＋n2＋n66。
列號從 0 起算。兩列的上行和下行頻寬等級分別相同。

| 列號 | 各載波描述子位移 3（十六進位） | 各載波的接收層數 |
|---|---|---|
| 245 | 09 09 0c 0c | 2、2、2、2 |
| 246 | 09 09 08 0c | 2、2、4、2 |

若取低三位，第三個載波的 4 會排在 0 後面，與原廠順序相反，導致整張表退回只比頻段。
取低兩位時，0x0c 和 0x08 同級，接著比到接收層數，2 正好排在 4 前面。
這也保留了單載波 0x09 與 0x0a 的區別。

直接比較各來源相鄰的原廠列，合計 63,552 列。此對照不使用產生器的排序或例外處理。

| 來源 | 卡數 | NR-CA 路由列數 | 低三位逆序處數 | 低兩位逆序處數 |
|---|---:|---:|---:|---:|
| 一加 13 | 43 | 10,061 | 0 | 0 |
| 一加 15 | 61 | 28,376 | 0 | 0 |
| 一加 15R | 20 | 16,872 | 3 | 0 |
| 內建來源卡 | 34 | 8,243 | 0 | 0 |

`RouteReplayTest.stockControls` 另用二分搜尋回放兩種假設。一加 15R 這三張卡各有一處逆序，
按低三位查各漏兩列，按低兩位查都能找到。這是離線查表結果，不能推算實機當機次數。

### 離線重現

使用一加 13 的 43 張卡、RFFE 掃描樣本、全部合併、開啟內建 5G 組合。
列號從 0 起算。測試會從兩種排序的結果還原 1.4.14 的 RES，核對雜湊與各列出現次數。

```sh
RFCARD_FIXTURES=/path/to/fixtures ./gradlew :core:test \
  --tests '*RfCardNrcaTest' --tests '*RouteOrderTest' --tests '*FiveGPackTest' --info
```

把每列自己的鍵拿去做二分搜尋，再從下界往後掃同鍵列，1.4.14 的 723 列有 302 列掃不到，
其中只含 n1 和 n78 的 27 列有 23 列掃不到。例子是 n78A 主載波搭 n1A、兩邊都能上行。
查第 244 列的鍵會落到第 252 列，已經進入 n78＋n3。重排後同鍵的兩列在 247、248，
從 247 起都掃得到。全部 723 列都能用自己的鍵找到。

這個實驗只驗證表的順序。拿 RRC 紀錄來查時，一列可以服務多種頻寬和層數，
原廠也有單上行紀錄只找得到雙上行路由的情形。保留原本按頻段找起點、逐列檢查上限的
`foundRow` 模型，另驗證每個可當主載波的頻段。只含 n1 和 n78 的 59 筆紀錄共有 75 種選擇，
重排前後都有路由，其中 19 種的第一條可用路由改變。這些數字不能用來推算實機分配失敗次數。

## 單載波的第二列

只看 12 位元組描述子、單一 NR 頻段群組、上下行頻寬等級都是 A 的紀錄。
以一張卡的一個頻段為單位，檢查 7.4 指到的頻段群組及 5.68 的所有列。
同一頻段可能同時有一層與兩層上行的紀錄，因此要先按卡號與頻段分組。

| 來源 | 有 `ul_ant=2`，有兩種描述子 | 沒有 `ul_ant=2`，只有第一種 | 其他情形 |
|---|---:|---:|---:|
| 一加 13 的 43 張原廠卡 | 26 | 587 | 0 |
| 內建的 34 張來源卡 | 106 | 544 | 0 |

每一對描述子只有位移 3 不同。第一列為 `0x09`，列尾 16383，第二列為 `0x0a`，列尾 8191。
部分卡共用相同內容，不能把 132 組當成 132 種硬體。按頻段、描述子、資源與列尾去重，
兩組來源各有 10、15 種成對的表。內建來源卡的 n1 有 15 份，去重後剩兩種。
一加 13 的原廠範例來自 n41 和 n78，其中四份 n41 的兩列使用不同發射路徑。

原來的 `bgFits` 會接受兩列，`firstOrNull` 卻只帶入第一列。以 1306 合入 0542 為例，
n1 第一列轉譯後是原有的路徑 16、19、22、24、29、31。第二列轉譯後也用這些路徑，
但描述子和列尾不同。現在保留來源卡中符合上述配對的第二列，獨立轉譯並檢查資源，
不改第一列、功率設定或 RRC 紀錄。找不到配對或第二列無法轉譯時，保留原有的合併結果。
不把這個判準套到多載波，也不假定描述子的位移 3 就是上行層數。

同一份 0542 全合併範例，5.68 的 n1、n3、n40 各多一列，n41 原有的配對保持不變。
NR-CA 仍是 1,998 筆。用 `foundRow` 展開 2,358 種主載波選擇，第一條符合的路由內容都沒變。
實機是否另有查找第二列的條件，仍要靠實際配置與分配結果驗證。

`sortVariants=false` 重現歷史 Python 結果。單獨指定 `preserveSinglePairs=false`
可重現已排序、只取第一列的版本。上面的測試指令同時檢查這三種輸出。
