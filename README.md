# RFCard Studio

[繁體中文](README.zh-TW.md)

> [!CAUTION]
> **Qualcomm phones only.** Phones with a MediaTek (Dimensity), Samsung Exynos, Google Tensor or other non-Qualcomm
> chip cannot use this app.

Gives a rooted Qualcomm phone more LTE CA, EN-DC and NR-CA (5G SA) band combos, taken from the RF cards the phone already carries. There is a [desktop app](#desktop-app-macos-windows-linux) too, which also works where a phone shows its DIAG port without root.

<img src="docs/screenshot.png" alt="RFCard Studio on a OnePlus 13: RF card 0542 with 186 LTE CA and 238 EN-DC combos, the bands as contacts along the card's edge, and the added combos as coloured carrier strips" width="320">

A phone's modem firmware holds dozens of RF cards, one per board layout, and uses the one that matches the hardware.
The China model's card often lists far fewer band combos than the international one. This app reads all of them,
finds the combos your card lacks, keeps only those your hardware has the paths for, and writes the result where the
modem looks first. The modem's own file is never touched: remove the override and everything is as it was.

It takes every combo the other cards have, LTE CA, uplink CA and EN-DC alike, wherever in the world they are used,
and lowers a band to two antennas where four do not fit. In an offline build for the OnePlus 13 (OxygenOS 16.0.10.600,
card 0542), the 1.4.17 defaults increased LTE CA from 132 to 785 records and EN-DC from 64 to 507.

> [!WARNING]
> The app has read back overrides on the OnePlus 13 (0542), the China OnePlus 15 running the international ROM
> (CPH2747, card 0305) and the realme Neo8 (0703). A bad override can leave the phone without signal until
> you remove it, which works from the app without signal. Let the app back up the modem partitions first. Whether a
> network uses the added combos is up to the carrier.
>
> On China hardware flashed with the international ROM, do not relock the bootloader: a relocked one no longer reaches
> fastboot, and if the phone then fails to start, only EDL (9008) is left, which takes an authorised tool.

And, as threads on XDA have always opened:

```c
#include <std_disclaimer.h>
/*
 * Your warranty is now void.
 *
 * I am not responsible for bricked devices, dead SD cards,
 * thermonuclear war, or you getting fired because the alarm app failed. Please
 * do some research if you have any concerns about what this app does
 * before writing with it! YOU are choosing to make these modifications.
 */
```

## The aim: more combos

This project exists to add band combos: the ones the hardware can run and the stock card does not list. When a build
goes wrong, the thing to fix is the build (the routes, their order, the resources they name), so that the combos stay.
Cutting combos until the trouble stops is not a fix. Anyone who wants fewer combos already has the stock card.

- That no stock card does something is a lead to follow, not proof that the hardware cannot do it.
- A combo is given up for good only on evidence that the hardware cannot run it, and only as far as that evidence goes.
- A build with fewer combos is a fair experiment, but a crash that goes away with it does not prove those combos
  impossible: taking rows out also changes the length of the route tables and where the modem's search lands in them.

Some versions below do leave combos out. Where the reason is a rule read off the stock cards, or a crash that is not
explained yet, that is open work, not a settled limit of the hardware.

## Routing options in 1.4.17

The reissued Android APK has version code 35. All three switches in **Combo options** default to on in both apps.
Upgrading from lab.4 keeps saved choices.

- **Two-band LTE routing** uses existing RF resources on the phone to add LTE band pairs.
- **CMN resource synthesis** builds missing LTE resources from the phone’s RF paths. It requires two-band LTE routing.
- **EN-DC expansion** uses LTE routes and CMN resources to add EN-DC combos. It requires both EN-DC and CMN synthesis.
  The preview groups 041d settings by where they appear on stock cards, including settings seen only on other cards.

These options apply only when merging all cards. Turning off a prerequisite suspends the dependent options and preserves
their settings. Installing the update leaves the modem unchanged. To apply the new combos, run **Find combos** again,
check the preview and make a backup before writing. [Routing and offline checks](docs/cmn-trial.md)

## Phones

The table compares the number of records on the stock card and in the override. Different antenna and uplink configurations count separately. The OnePlus builds used 1.4.15 and the POCO build used 1.4.2, all without the built-in 5G combos. The realme counts come from a 1.4.15 report from the phone.

| Phone | Chip | Written to a phone | Card | LTE CA | EN-DC | NR-CA |
|---|---|---|---|---|---|---|
| OnePlus 13 | SM8750 | Yes, runs normally | 0542 | 132 → 767 | 64 → 434 | 66 → 1679 |
| OnePlus 15 | SM8850 | Yes, international ROM | 0305 | 139 → 1196 | 76 → 588 | 113 → 1500 |
| OnePlus 15R / Ace 6T | SM8845 | No | 0355 (China) | 76 → 429 | 0 → 0 | 59 → 604 |
| OnePlus 16 | SM8975 | No | 0601 | 157 → 435 | 82 → 585 | 133 → 599 |
| realme Neo8 | SM8845 | Yes, override read back | 0703 | 54 → 283 | 0 → 0 | 57 → 742 |
| POCO F8 Ultra / Redmi K90 Pro Max | SM8850 | No | 1315 (1.4.2) | 1378 → 2240 | 1771 → 2002 | 817 → 1411 |

> [!IMPORTANT]
> **If you need 5G NSA, I'd skip the China-market OnePlus Ace 6T (PLR110) and the realme Neo8 (RMX8899).**
> The two phones come from different OPPO sub-brands and use the same Snapdragon 8 Gen 5 chip.
> The testers' Ace 6T and Neo8 loaded cards `0355` and [`0703`](#realme-neo8), respectively. Both cards have [a single transmit chain](docs/rf-card-override.md#why-the-ace-6t-gets-no-en-dc),
> so RFCard Studio can't add the LTE and NR dual connectivity (EN-DC) that 5G NSA requires. If your carrier only
> offers 5G in NSA mode in your area, these phones stay on 4G. The extra NR-CA combinations in the table are for
> standalone 5G (SA).

### OnePlus 13

China hardware (PJZ110) on the international ROM (CPH2653). **The same card number can use different files.** On `15.0.0.864`, card 0542 uses `0542_0_0_res.dat` and `0542_0_0_cmn.dat`. On `16.0.10.600`, both names have one fewer `_0`. Starting with 1.4.17, both Android and desktop use the matching pair of paths in the firmware's MBN. If the mounted directories yield no cards, Android reads them directly from the active slot's modem firmware partition in read-only mode.

**OxygenOS 15 device test.** [XDA tester tsun9100](https://xdaforums.com/t/root-rfcard-studio-more-lte-ca-en-dc-and-nr-ca-combos-from-the-rf-cards-your-qualcomm-phone-already-carries.4813740/post-90885485) wrote an override for card 0542 with 1.4.17-beta.2 on `15.0.0.864`. After the modem restarted, the app found 24 cards in the mounted firmware. The RES read back from the modem matched the offline build byte for byte, and the CMN matched the original. The app showed 132 → 747 LTE CA, 64 → 427 EN-DC and 66 → 1,606 NR-CA records. The report showed three active LTE carriers on Chunghwa Telecom (20, 10 and 20 MHz) and no spontaneous modem crashes.

**Offline checks for the 1.4.17 reissue.** With all three options on and the built-in 5G pack off, 0542 yielded
762 LTE CA and 499 EN-DC records on 15.0.0.864, and 785 and 507 on 16.0.10.600. Enabling the pack on 16.0.10.600
raised EN-DC to 630. The beta.2 device report above used none of the three routing options.

Every version below was checked offline on all 43 cards.

- Up to 1.1.3: twelve Taiwan combos only (186 LTE CA, 238 EN-DC). Written, ran normally.
- 1.2.2 (797 LTE CA, 500 EN-DC): the modem crash-looped whenever the network set up some of its combos. Some rows gave two bands one receiver, which no stock row does.
- 1.2.4: those rows left out (425 EN-DC). Written on 12/16, runs normally.
- 1.2.5: each band on an RX PLL of its own, so every EN-DC combo that fits is built (500). Written on 12/16, runs normally.
- 1.3.0: adds NR-CA (5G SA, n78C and n78A + n78A next to the other bands): 64 → 509 EN-DC, 66 → 1696 NR-CA. Written on 12/17, the modem came back.
- 1.4.0: can also take EN-DC and NR-CA combos, and only those, from another phone's cards. With the 34 cards of the POCO F8 Ultra / Redmi K90 Pro Max firmware (SM8850, xiaomi.eu OS3.0.310.0): 509 → 656 EN-DC, 1696 → 2068 NR-CA, LTE CA unchanged. Written on 12/17, the modem came back.
- 1.4.2: up to 1.4.1 some EN-DC combos crashed the modem when the network set them up: two bands transmitted on one device, or n78 was given a receiver only the other phone has. 1.4.2 leaves those out: 509 → 434 EN-DC; with the other phone's cards 656 → 530 EN-DC and 2068 → 2036 NR-CA. Written on 12/17, no crash since.
- 1.4.5: no transmit power class from another phone's cards that this phone's cards do not have: 2036 → 2025 NR-CA.
- 1.4.9: a path number is read as the two bytes it is. 0542's own paths end at 220, but 26 of the 43 cards have paths above 255, and their combos had been translated by the low byte alone. Two bands of an LTE CA or NR-CA row no longer transmit through one device, as in EN-DC already: 783 → 761 LTE CA, 2025 → 1998 NR-CA with the built-in 5G combos. The build before held 62 such LTE rows, ten of them B1 + B3 + B8 with B3 and B8 on one device. The modem had crashed four times on 12/17 with those three bands (`trm_rf_alloc.cpp:1696`, bands 0x85); these rows were likely why, not confirmed.
- 1.4.12: a new resource no longer names one LNA input twice (the OnePlus 15's B7, below). 0542's build is byte for byte that of 1.4.11. With an international card as the phone's own it is not: 0550 with 0680 as a source had B28 at four antennas on paths 119, 120, 119, 120, in 42 rows.
- 1.4.13: a path of another card that 0542 has as it is (the same number, bands and devices, setting for setting) is used as that card uses it, also where 0542's own rows never use it (below, the Ace 6T). 0541 then gives six B39 combos: 761 → 767 LTE CA.
- 1.4.14: the LTE CA and EN-DC routes within each band tuple are sorted in the order the stock cards keep. The combos are the same as 1.4.13's.
- 1.4.15: new NR-CA routes also follow the order of the stock cards. With the built-in 5G combos enabled, 0542 gains a second single-carrier route for two uplink layers on each of n1, n3 and n40. Counts stay at 767 LTE CA, 530 EN-DC and 1,998 NR-CA combos. [How the routes were checked](docs/route-replay.md#單載波的第二列)

### OnePlus 15

**International ROM: works.** A China OnePlus 15 on the international ROM (CPH2747, OxygenOS 16), card 0305, written with 1.4.9 on 12/18: 139 → 1179 LTE CA, 76 → 543 EN-DC, 105 → 1220 NR-CA (OxygenOS 16's 0305 is not the same as 17's). On Chunghwa Telecom it aggregates B7 + B7 + B3 + B3, a combo 0305 does not ship with.

On OxygenOS 17 (CPH2747_17.0.1.203) and another network, a second one's modem crashed within minutes of a write with 1.4.11: `trm_rf_alloc.cpp:2441`, bands 0x41 (B1 + B7), and once 0x5 (B1 + B3). 0305 has B7 on two antennas: two sets of paths (290 / 291 / 660 / 661 and 300 / 301 / 662 / 663) on the same two LNA inputs. Up to 1.4.11 a build joined the two sets into B7 at four antennas, in 151 rows, which no row of stock 0305 does. 1.4.12 leaves such a resource out, so B7 stays at two antennas: 1307 → 1196 LTE CA records with all 336 band combos kept, EN-DC and NR-CA as before. Found and fixed by boy12hoody ([#1](https://github.com/jason5545/rfcard-studio/pull/1)). On that phone 1.4.12 ran 22 minutes without a crash on Beeline, then crashed the modem 5 times in about 2.5 minutes on Ucell. 1.4.14 keeps every combo and sorts the LTE CA and EN-DC routes within each band tuple in the order the stock cards keep. The same phone ran it without a crash for 30 minutes on Ucell, 25 on Uzmobile and 15 on Beeline ([docs/route-replay.md](docs/route-replay.md)). "Find combos" also ran out of memory there (60 cards, a 256 MB heap); 1.4.12 asks for the large heap (512 MB on that phone) and builds fewer cards at once. Where the heap stays at 256 MB it may still run out.

**Tests on n41 with the China ROM (PLK110) on China Mobile SA**

- Up to 1.4.4, with the built-in 5G combos on, the phone connected on n28 only, not on n41. That build held two more n41 + n28 combos whose transmit power class takes two n41 power amplifiers.
- 1.4.5 leaves such combos out. The phone still would not connect on n41, and its modem crashed five times after the write; with the built-in 5G combos off it did not.
- Every build up to 1.4.8 took only the low byte of a path number. 0305 has 418 paths up to 970, so n41's transmit path 316 was written as 60 (B8's receive path) and n79's receive path 490 as 234 (B3's transmit path): 1,093 such places in the build without the built-in combos. The checks against the phone's hardware looked up the low byte too. 0305 has two n41 transmit paths, on two transmit devices.
- 1.4.9 reads both bytes. Whether this is what crashed that phone is not confirmed: the build without the built-in combos had the same wrong rows and did not crash, and the crash message (`trm_rf_alloc.cpp:2441`, bands 0x80 0x0 0x0) names one band without saying which. 1.4.9 has not been tried on the China ROM yet.
- 1.4.10: on China hardware with a China SIM in it, with the built-in 5G combos on, the app offers a test when the modem crashes by itself after a write (and from the settings at any time). With the person's consent it writes a baseline without the combos in question, adds them back by halves, restarts the modem twice for each batch and watches for a crash and for each SIM coming back to its band, then keeps what showed nothing wrong and saves a record that can be sent. Of the 233 combos the built-in ones gave 0305 on 1.4.9, 230 are of bands its own cards combine too, in 64 groups by their bands, and they bring 43 band groups those cards do not have; which of them the modem crashed on is not found, and this is how the app asks the phone. Not run on a phone with a China SIM yet.

0305 on PLK110_17.0.2.301, all 61 cards checked offline:

| Version | LTE CA | EN-DC | NR-CA | With the built-in 5G combos |
|---|---|---|---|---|
| 1.4.2 | 139 → 1097 | 76 → 510 | 113 → 1060 | |
| 1.4.5 | | | | 569 EN-DC, 1227 NR-CA |
| 1.4.9 | 139 → 1307 | 76 → 588 | 113 → 1500 | 631 EN-DC, 1690 NR-CA |
| 1.4.10 | | | | the same; the test starts from 591 EN-DC, 1500 NR-CA |
| 1.4.12 | 139 → 1196 | 76 → 588 | 113 → 1500 | the same as 1.4.9 and 1.4.10 |
| 1.4.13 | the same file as 1.4.12 | | | |
| 1.4.14 | the same combos, routes in the stock cards' order | | | |

### realme Neo8

A tester saved a report with 1.4.15 on a realme Neo8 (RMX8899, Android 17, firmware `RMX8899_17.0.2.300(EX01)`).
The app read the override for card 0703 from the modem’s file system. The CMN matched the stock file. All 49 paths
that use an envelope tracker point to the same output. The EN-DC count stayed at zero.

**The Ace 6T firmware includes the same CMN file the Neo8 uses.** The tester's Ace 6T loaded card `0355`,
but firmware `PLR110_16.0.10.500` also ships with `0703`. We extracted `0703_0_cmn.dat` from `rf_config_0703_0_0.mbn`
and converted it to the modem's EFS format. All 9,260 bytes matched the stock CMN read from the Neo8, as did all
75,059 bytes after decompression.

The override added 229 LTE CA records and 685 NR-CA records. One of the new LTE combinations is B8 + B3 + B3.
An offline check found a matching route for every added record. The report captures only the connection at the
time it was saved. Both SIMs were on LTE B8 (5 MHz) without carrier aggregation.

### Others

- **OnePlus 15R / Ace 6T (PLR110):** all 20 cards checked offline. In 1.4.15, new four-carrier NR-CA routes on 0602, 0603 and 0604 follow the stock order. Six (0350, 0355, 0700–0703) have no EN-DC combos of their own: EN-DC stays as it was, only LTE CA and NR-CA are added. The China model loads 0355, one of these six, as a tester's Ace 6T reported. All six have one transmit chain: every transmit path of theirs goes through one envelope tracker output, where 0351–0353 (the same China bands, with EN-DC) also have a second tracker, its companion part and a power amplifier on RFFE bus 32. Of the 127 stock cards whose trackers can be read (OnePlus 13, 15, 15R and 16), the 20 with one transmit chain have no EN-DC, and none of 0355's 76 LTE CA records sends on two bands at once. EN-DC and UL CA across bands both need two transmissions at the same time, so the app adds neither: where a network has 5G as NSA only, the Ace 6T stays on 4G. From 1.4.13 the app and the desktop program say so on the card when the phone's card has one transmit chain. What the app adds to 0355: LTE CA 76 → 429 (367 up to 1.4.12) and NR-CA 59 → 604 (102 with n28). 0355's cmn has paths it uses in no row of its own, with the devices 0351 routes them through (B1 on 32, B3 on 68, B41 on 133 and 134); from 1.4.13 such a path is used as 0351 uses it. Combos with B28 stay 1 → 81, 37 of them with UL on B28; B28 / n28 are split from 0352 as on the other China models, 28B as a secondary carrier only. This is read from the cards; no Ace 6T has written a build yet. 1.4.13 stops when it reads 0355, which has no EN-DC table; fixed in 1.4.14.
- **OnePlus 16 (PYB110):** supported from 1.1.1, all 10 cards checked offline. Its route descriptors have a new 10-byte layout, read on their own terms. Which card the China model loads is not known yet.
- **POCO F8 Ultra / Redmi K90 Pro Max (myron):** supported from 1.4.1 with the phone's own cards, no files to add. Up to 1.4.0 the app did not find them (they are in a partition of their own) and could not add EN-DC to 1315 and 1316. All 34 cards checked offline (33 in the China firmware). Card 1322 on 1.4.2: 374 → 641 LTE CA, 155 → 385 EN-DC, 348 → 694 NR-CA. Which card a phone loads is not known yet. No B28 / n28 sub-band option: all its cards split those bands already.

Checked offline means: with the RF cards from the official firmware (PLK110_17.0.2.301, PLR110_16.0.10.500, and PYB110
with modem MPSS.KI.1.0-02874.5; the OnePlus 13's from CPH2653; myron's from xiaomi.eu OS3.0.310.0), each card in turn as the phone's own and every other card as a source, alone and
merged. The app checks each build. A separate test reproduces the historical Python output for byte comparisons.
The OnePlus 15R / Ace 6T, OnePlus 16 and POCO results come from offline tests only. The realme Neo8 counts come
from the phone report. We checked the routes in the attached override.

The China cards end up with fewer
combos than the same phone's international cards ship with (785 LTE CA records on 0542 in 1.4.17 on OxygenOS 16, compared with 1,445 on 0550), so the modem has
handled tables that size before; an international card as the phone's own ends up above any stock card.

## Using it

You need root (Magisk, KernelSU or APatch), a Qualcomm modem and Android 12 or later.

1. Open the app and allow it root. The card shows what the modem uses now.
2. Tap **Find combos**. Nothing is written yet. Tap a total to switch between LTE CA, EN-DC and NR-CA. Tap bands to filter the list, or use the grid button to see all bands.
3. Tap **Write and restart the modem**. A backup of the modem partitions goes to `Download/RFCardStudio` first. Keep
   it private: it holds the IMEI and the radio calibration.

To go back: settings (top right) → **Remove the override**.

**When something goes wrong.** If the modem crashes after a write, the notice says how often and why, in the modem's own
words. From 1.4.8 **Save a report**, on that notice and at the end of settings, puts a zip in `Download/RFCardStudio` that can
be sent as it is: why the modem crashed (the kernel's log, and on OPLUS firmware its own record, which outlasts a restart),
the phone's model and firmware, the bands it is on, and the override in place. No IMEI, phone number or cell identity.

If a report shows an implausible year for a modem crash, such as 2070, update to 1.4.16 or later and tap
**Save a report** again. You do not need to rewrite the override. The app checks each timestamp against the date
in the same OPLUS record and gives a separate count of records it cannot date.

**B28's upper half (28B) on China models.** China boards have no 28B part of their own. From 1.4.6 the China OnePlus 13
runs LTE's 28B through 28A's own part, receiving and transmitting. By default 28B is a secondary carrier and the modem
keeps off the operator's 28B channels; with **Allow 28B as the main carrier** on, the phone uses them as its main carrier
too. On Taiwan Mobile's 9560 this works: on 12/18 the phone stayed on it with voice and data, then on the move changed
cells 20 times among 12 cells on 9560 with data going through on every one. A cell has to put its random access where
28A's part transmits; one cell seen so far (PCI 429) puts it higher and does not answer: with B28 locked alone the
phone does not connect there (12/18, 189 preambles unanswered). With the switch on and no band locked the phone can
still settle on that cell's 9560 while idle. On 12/21 it did, at weak signal some 1 km from the base station (RSRP
-115 to -120 dBm): the first data waited some 36 seconds (11 connection requests, 220 preambles unanswered) until the
phone moved by itself to B3 of the same base station and connected at once. On the other days of daily use, 12/18 to 12/20,
with the switch on and no band locked, the main carrier was B1, B3 or 5G SA, and 9560 was paired with it as a
secondary at normal signal strength and quality. That one cell at weak signal is the only case seen, and the switch
stays on in daily use. The China OnePlus 15 receives
28B through band 20's port and uses it as a secondary carrier only (not measured). Channels that fit in the lower half
(28A) stay there. It needs KernelSU and a restart of the phone; see [docs/rf-card-override.md](docs/rf-card-override.md).
From 1.4.11 this is not offered where KernelSU was loaded after the phone started (a temporary root) or the bootloader is
locked: the calibration module has to run while the phone starts. A module installed before can still be removed.

**Built-in 5G combos.** Turn on **Built-in 5G combos** in settings and tap **Find combos**. The **All** build uses
the phone’s own cards first, then adds EN-DC and NR-CA combos from the 34 cards of the POCO F8 Ultra / Redmi K90 Pro Max.
LTE CA uses the phone’s own cards only. From 1.4.5 an NR-CA combo of the other phone is left out when it states a
transmit power class none of this phone’s cards has. The switch is hidden on the source phone itself and on the OnePlus 16, which
uses a different route format.

**Testing the built-in 5G combos (1.4.10).** On China hardware with a China SIM in it (an operator code that begins
with 460), a modem that crashes by itself after a write with the built-in combos brings up an offer to find the
combos behind it; **Test the built-in 5G combos** in settings asks for the same. Nothing runs without consent, and the
offer says at length what the test does and costs. The test:

1. writes a baseline: the build with only those built-in combos whose bands the phone's own cards do not combine, made
   of band groups those cards have, so nothing the phone's own cards give is changed (3 of 233 on the China OnePlus
   15's 0305, 27 of 415 on the China OnePlus 13's 0542), and restarts the modem twice. If the modem crashes by itself
   on it, or no SIM registers, there is no baseline: nothing is tried and what was in place before goes back;
2. gives the rest back by halves, in groups by their bands (64 on 0305, 88 on 0542). For each batch the modem is
   restarted twice and watched for a crash nobody asked for and for each SIM coming back to the technology and NR band
   it was on. A batch that passes stays; one that fails is split; a group that fails by itself is left out. A trial that
   could not be watched decides nothing and is tried once more;
3. tries each group it left out again by itself, to tell a group that never runs from two that do not go together;
4. leaves the build of what passed, and saves a record: `report.txt`, `experiment.json` and a README that says how to
   read them. The app asks whether to send it; it uploads nothing.

With nothing wrong that is four restarts, about five minutes; one bad group among 64 takes some fifteen trials. Each
restart is about a minute without signal on both SIMs. What the test left out stays out of later builds while the China
SIM is in. A result means that nothing wrong was seen at that place on that network: the app cannot see whether the
network used a combo, and a crash that needs a particular cell does not show at home.

Run once, on 12/19, on a China OnePlus 13 (card 0542, Taiwan SIMs, taken for a China SIM by a switch that is not in the
release): the baseline and then all 88 groups passed in four restarts of 80 s each, and the build left in place was byte
for byte the one from before the test. The halving, the check of a group by itself and going on after a break have run
against a simulated phone only.

Since 1.4.1 the app includes a list of combos and routes (`app/src/main/assets/myron-5g.txt`) extracted from xiaomi.eu
OS3.0.310.0 with [`five_g_pack.py`](https://github.com/jason5545/qcom-rfcard-efs-override/blob/main/tools/five_g_pack.py).
The output matches builds from the original cards byte for byte. The app translates the routes to the phone’s paths and
checks them like any other card’s, though they were designed for different hardware. Two uplink carriers in one NR band (n78C uplink, say) from an SM8850 card are
not confirmed to be encoded the same way on an SM8750 phone.

The app is in English, 繁體中文, 简体中文 and 日本語, and has no permissions: it never goes online.

## How it works

[docs/rf-card-override.md](docs/rf-card-override.md) describes the files, the checks every route passes, and how the
source cards are merged. The generator is a Kotlin port of
[qcom-rfcard-efs-override](https://github.com/jason5545/qcom-rfcard-efs-override).
See [route verification](docs/route-replay.md) for the changes to route ordering and single-carrier pairs.

| Path | Contents |
|---|---|
| [`core/…/rfcard`](core/src/main/kotlin/im/hiroki/rfcardstudio/rfcard) | Reading RF cards and building the override; the Android app and the desktop app share it |
| [`app/…/modem`](app/src/main/java/im/hiroki/rfcardstudio/modem) | Android: root, the modem's file system, backup, restart |
| [`app/…/ui`](app/src/main/java/im/hiroki/rfcardstudio/ui) | Android: the interface (Jetpack Compose) |
| [`helper`](helper) | Android root helper in C. Under `/rfc/` it can write only the RES and CMN pairs with `_0` or `_0_0` names. |
| [`desktop/…/diag`](desktop/src/main/kotlin/im/hiroki/rfcardstudio/diag) | Desktop: DIAG over USB, a serial port or adb, and the modem's file system over it |
| [`desktop/…/desktop`](desktop/src/main/kotlin/im/hiroki/rfcardstudio/desktop) | Desktop: the window (Compose Multiplatform) and a command line |

## Desktop app (macOS, Windows, Linux)

`desktop/` is the same generator with the modem at the other end of a cable. It reaches the modem in one of two ways:

- **DIAG port, no root.** The phone shows its DIAG interface by itself and the program claims it over USB. A phone
  shows it in factory test mode (`adb reboot ftm`, where the firmware still allows it) or with a USB setting that
  includes `diag`. The phone's card files cannot be read this way, so they come from elsewhere. By default they are
  downloaded for the phone's firmware: adb tells which build the phone runs (USB debugging on, no root needed), only
  the card files of the modem partition are fetched from OPLUS's update server, and they are kept on the computer for
  the next time. The server offers the latest build only: a phone on another one is told so, and no other build's
  cards are used. Or they come from a folder: the unpacked modem image of the firmware the phone runs
  (`image/modem_pr/mcfg/configs/mcfg_ddr/rf/`; the folder is searched, so the image's top folder will do).
  «Enter factory test mode…» does the first for you: it looks for a phone with adb (and, with the cards downloaded,
  fetches them first: in test mode adb may not see the phone), restarts it with `adb reboot ftm` and asks what the
  phone shows. A dark screen with a line of Simplified Chinese is the test mode: the program then
  has the phone put its DIAG interface on USB and reads it, and «Leave test mode» restarts it when you are done. A
  phone that comes up as always has firmware that no longer does this, and needs root (the Android app, or the adb
  way here).
- **adb, rooted phone.** The phone's own `/vendor/bin/diag_socket_log` connects the DIAG port to the computer through
  `adb reverse`, and the card files are read off the phone. The USB setting stays as it is.

It finds combos, shows them, writes the pair and reads it back, removes it again, and saves the pair as files for
another tool. Before it writes, removes or restores anything it backs up what is in place to the computer, and from
1.4.14 it lists those backups and can restore one ([docs/desktop-backups.md](docs/desktop-backups.md)). It restarts nothing:
a change takes effect when you restart the phone. It does not do the B28 / n28 sub-bands, SM8650's older cards or
the partition backup; those are the Android app's.

The Android and desktop packages are on the [releases page](https://github.com/jason5545/rfcard-studio/releases).
Download a DMG for macOS (Apple Silicon, signed with a Developer ID and notarized by Apple), an MSI for
Windows (x64) and a DEB for Linux (amd64). Each carries adb. The Windows package is not signed: SmartScreen asks
before it runs the installer («More info», then «Run anyway»). From the source:

```sh
./gradlew :desktop:run                      # the window; needs JDK 25
./gradlew :desktop:run --args="ports"       # what is plugged in: DIAG interfaces, serial ports, adb's phones
./gradlew :desktop:run --args="scan"        # the RF card in use, over the DIAG port; --adb before it for a rooted phone
./gradlew :desktop:run --args="firmware"    # the card files of the adb phone's build, downloaded; or name a build: firmware PLR110_11.A.65_0650_202608071634
./gradlew :desktop:packageDmg -PbundleAdb   # or packageMsi, packageDeb: a package for the system it runs on, with adb inside
```

`--port` names a port other than the one found: `VID:PID[:interface]`, a serial port (`COM5`, `/dev/ttyUSB0`:
what Qualcomm's Windows driver and Linux's `option` driver make of the DIAG interface) or `tcp:HOST:PORT`.

**Windows.** A package built with `-PbundleAdb` carries adb (Google's build, out of platform-tools), which the program
uses where the computer has none of its own. adb needs no driver on Windows 8.1 and later for a phone whose adb
interface carries Microsoft's WINUSB descriptor; the OnePlus 13's does (read off the phone: compatible ID `WINUSB`
and adb's device interface GUID). Its DIAG interface carries none, so Windows gives that no driver by itself: for
the DIAG port, put WinUSB on that interface with [Zadig](https://zadig.akeo.ie/) (Options › List All Devices, the
phone's entry whose USB ID ends in 00, WinUSB, Install Driver); the program says so when it finds the interface and
cannot open it. With Qualcomm's own driver instead, the interface is a COM port to name under Port. A rooted phone
through adb needs neither.

What was tried (2026-12-18, macOS, OnePlus 13 CPH2653 on 16.0.10.600, RF card 0542):

| | |
|---|---|
| Both ways to the modem | Read the scan, the pair in place and `/rfc/`; the two ways give the same bytes as the Python tools |
| Writing | A probe file under `/rfc/` written, read back, synced and removed again: 1,500 bytes both ways, and 60,000 bytes (more than a card file) through adb. The window has not written a card's pair to a phone yet |
| The window | Read this phone through adb: card 0542, 43 cards, and the pair the Android app wrote (783 LTE CA, 530 EN-DC, 2,035 NR-CA) |
| Without root | Not shown: the DIAG interface was switched on with root for the test (below) |
| Downloaded cards (1.4.13) | OnePlus 13 (CPH2653_11.F.94_2940_202609141259) from the global server, some 7 MB: its 43 cards are the phone's own byte for byte. China Ace 6T (PLR110_11.A.65_0650_202608071634) from the China server, some 18 MB: its 20 cards are those of the whole firmware unpacked |
| Windows, Linux | No phone was tried there. The Desktop workflow builds the package on Windows, macOS and Linux and starts what it built: the program lists the USB interfaces and serial ports, asks adb for its phones and runs the adb that came with it |
| Serial ports | Not tried |

**Without root.** The DIAG interface was switched on with root for the test (`setprop sys.usb.config diag,adb`); from there on nothing used root. On this firmware `adb reboot ftm` brought up a screen saying the AT current test had been entered, yet the boot mode still read normal and USB showed no DIAG interface; whether a shell without root can switch it on there was not tried (this phone's shell is root). People report that newer OnePlus 15 firmware no longer enters the mode at all. So whether a phone without root can show its DIAG interface depends on its firmware.

## Building

JDK 21 (JDK 25 for the desktop app), the Android SDK with platform 37, and the NDK.

```bash
./gradlew assembleDebug       # app/build/outputs/apk/debug/
./gradlew test testDebugUnitTest   # core, desktop and the app; RFCARD_FIXTURES=<folder> adds the tests against real cards
tools/verify-cards.sh PLR110  # every RF card of a firmware as the phone's own, plus a Python sample; see the script
cd helper && cc -I test/host -DNO_LIBDIAG -o /tmp/helper_test test/helper_test.c && /tmp/helper_test
```

## Credits and licence

[GNU General Public License v3.0](LICENSE). This began as a fork of [Efira](https://github.com/reyzzxx/efira) by
reyzzxx, a mobile network monitor; the part that talks to the modem comes from there. The fork with all of Efira is at
the tag [`full-efira-fork`](../../tree/full-efira-fork). Band numbers are set in
[Barlow Condensed](https://github.com/jpt/barlow) (SIL Open Font License). The desktop program asks OPLUS's update server for a firmware the way
[oplus-ota](https://github.com/fishing-agents/oplus-ota) by Reza Jelveh does (Apache-2.0; its protocol follows
[OTA Pulse](https://github.com/RemuruSama/OTA-Pulse) by RemuruSama), and unpacks with Apache Commons Compress
(Apache-2.0) and XZ for Java (0BSD).
