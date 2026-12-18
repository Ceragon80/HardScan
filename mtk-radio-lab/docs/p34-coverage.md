# Passive LTE decoding coverage (MT6897 / P34)

Two private field recordings were scanned in capture order. A DMF block was counted
only if the marker, header and whole payload were present. Stream 00 records use the
same header and total-length rules as L1CellScan. The ICD count requires a complete
D673 record and a valid SIM destination. The tested DSP matching rule checks P34
trace ID and argument length. It does not establish the meaning of every field.

| Check | Capture A | Capture B |
|---|---:|---:|
| Raw bytes after gzip | 80,012,426 | 108,770,500 |
| Complete DMF blocks (all streams) | 5,252 | 4,876 |
| Validated per-SIM ICD records | 13,656 | 12,675 |
| ICD records with an ID handled in 1.86 | 6,338 | 5,626 |
| ICD records named in the LTE dictionary without a 1.86 handler | 7,195 | 6,939 |
| ICD records not matched to one of those IDs | 123 | 110 |
| P34-matched DSP ID and length | 612,302 | 341,248 |
| Other framed DSP ID or length | 24,668 | 19,384 |
| Validated BSR V1 records, SIM1 / SIM2 | 2,031 / 4,868 | 5,668 / 804 |

An ID handled in the app is not a promise every field was decoded or exported.
For example, versions, sentinels, and cell context still matter. Neither capture
contains direct LTE UL/DL scheduling records ICD 0x700A/0x700D. The power-control DSP
record 0x16CE has a field named RB in P34, but its equivalence to scheduled PRB
is not established. PMI and actual transmission rank are not verified here;
RI is not a substitute. The table is about these recorded files, not all
messages the hardware could emit.

References:

- The matching P34 MDDB and its repository ICD document export provide the binary
  layouts used here; the original dictionary and field captures are not redistributed.
- [3GPP TS 36.321, §6.1.3.1](https://www.etsi.org/deliver/etsi_ts/136300_136399/136321/19.00.00_60/ts_136321v190000p.pdf#page=102)
  documents BSR formats and distinguishes a buffer-size index from a byte value.
- [MtkFilter](https://github.com/woodstone10/mediatek_elt_log_analysis-python/blob/main/MtkFilter.py#L437-L526)
  reads already interpreted ELT/MACE records, including named RB and power fields.
  Those names are leads, not proof of a raw P34 message or an equivalent metric.
- [MobileInsight's MTK parser](https://github.com/mobile-insight/mobileinsight-core/blob/master/mobile_insight/monitor/mtk_log_parser.py)
  is a reference for signaling, not validation of P34 PHY metrics.
