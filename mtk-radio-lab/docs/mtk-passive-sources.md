# Passive radio data sources on MT6897 / P34

## Observed in four archives

Replaying four private LTE captures with the app's validated stream framer yielded
3,370 accepted 0x7085 v2 reports, including 1,171 in the newest archive.
Each accepted message contained grants, granted/used bytes and pending bytes,
separate from the 0x7593 BSR indices already displayed. The newest extended
journal had 235 carrier-measurement, 206 PDSCH and 91 transmit-power records.
It had no LTE identity or RRC transition row. This does not imply there was no
connection or that the stream stopped. A state may persist without a transition
report; do not infer ECI/TAC from EARFCN/PCI alone.

No valid 0x7006 RAR, 0x7588 TA command or 0x7581 access-RAR TA records were
decoded in those archives. These IDs are in the P34 dictionary, not guaranteed
on the selected stream. This is coverage of the available captures, not a
claim that the modem cannot emit them. Private traces are not checked in.

## What to check next

| RAT | Confirmable path | Don't infer |
|---|---|---|
| GSM | Compare Android and passive RR/L1 during dedicated mode and idle: serving cell, RxLev/RxQual, TA and channel details when reported. | No RR → no claim of fresh TA; GSM TA is not LTE TA. |
| UMTS / WCDMA | Android RSCP/Ec/No/UARFCN/PSC; validate field captures against the matching 3G OTA/diagnostic descriptions for active set, BLER and uplink power. | A possible UE Rx–Tx time difference is not an LTE-style TA. More UMTS field data is needed to validate deeper decoding. |
| LTE | Source-scoped Android TA; P34 0x7006 absolute RAR, 0x7588 relative MAC adjustment after an anchor, 0x7581 separately labelled RAR observation. 0x7085 MAC UL is field-validated. | Do not merge a secondary timing-advance group into PCell, or show old values as new. Do not equate grants/bytes with allocated PRB, RI with actual layers, or TAC with TA. |

The same-firmware dump's `md1_mdmlayout` (when available) is a second dictionary
for Engineering Mode message IDs, lengths, fields, and stack identity. The
verified P34 EDB artifact contains the EDB only, not this sidecar. Match each
candidate against a passive capture from the exact firmware before using it.
Efira demonstrates EM reports (UL/DL RB, MCS, PMI, CQI, RI) on other MTK firmware;
neither source IDs nor field availability can be transplanted without verification.
A passive output surface can carry event-based reports, periodic reports, or
neither, regardless of what 3GPP defines.

## References

- [3GPP TS 36.321 §5.2: uplink alignment/timing-advance groups](https://www.etsi.org/deliver/etsi_ts/136300_136399/136321/17.07.00_60/ts_136321v170700p.pdf#page=33)
- [Android LTE Timing Advance, including unavailable outside active RRC](https://developer.android.com/reference/android/telephony/CellSignalStrengthLte#getTimingAdvance())
- [NSG vendor capabilities by chipset](https://www.qtrun.com/eng/nsg/) and [LTE screen](https://m.qtrun.com/help/LTECellTable.html); the screen documents fields, not their source on P34.
- [Cellular-Pro vendor listing](https://play.google.com/store/apps/details?id=make.more.r2d2.play.cellular_pro); detailed availability depends on the device.
- [4PDA netmonitoring thread](https://4pda.to/forum/index.php?showtopic=820777&st=20180); anecdotal TAG interpretation, not a binary specification.
- [Efira: independent LTE RAR candidate](https://github.com/reyzzxx/efira/blob/5e5649fd1b0487054cb4fa9104c4bbf5180d5cca/android/app/src/main/java/com/efira/app/modem/mtk/MtkAccess.kt) and [separate EM layout](https://github.com/reyzzxx/efira/blob/5e5649fd1b0487054cb4fa9104c4bbf5180d5cca/android/app/src/main/java/com/efira/app/modem/mtk/MtkLayout.kt#L7-L21). Source layouts are device/version-specific.
