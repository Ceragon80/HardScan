# Коды ICD в потоке модема и их имена

Описание ICD лежит в базе модема (MDDB, «ICD_Database_Info», документы LTE V3.4, IPDATA, IMS, NR; в скретчпаде
разобрано в `icd.json`). Код записи в потоке (u32 по смещению 44 сообщения 0xd673) связан с кодом документа так:

- **события (EVENT)**: поток = документ << 2 | 1 (SIM1), SIM2 = +1;
- **записи (RECORD)**: поток = (0x10000 + документ) << 2 | 1, SIM2 = +1.

Найдено 1.20 (проверка: 0x1d81d → 0x7607 ERRC_IntraRAT_Handover_Event, 0x1d809 → 0x7602 ERRC_State_Change_Event —
как и было разобрано раньше по данным). Поля описаны битами, младший бит первым, после u8 версии.

| Поток | Документ | Имя | В приложении |
|---|---|---|---|
| 0x1d401 | 0x7500 | EL1_txPower_Headroom_Event (каждые 20 мс) | PHR |
| 0x1d631 | 0x758c | EL2_PDCP_Configuration_Event | радиоканалы: SN, EEA/EIA, discard, ROHC (1.42) |
| 0x1d64d | 0x7593 | EL2_MAC_BSR_MAC_CE_Event | — (это и был «0x1d64d 44/с») |
| 0x1d802 | 0x7600 | ERRC_RLF_Event | RLF |
| 0x1d809 | 0x7602 | ERRC_State_Change_Event | состояние RRC |
| 0x1d81d | 0x7607 | ERRC_IntraRAT_Handover_Event | хэндоверы |
| 0x1d859 | 0x7616 | ERRC_MEAS_Config_Event | конфигурация измерений |
| 0x1da01 | 0x7680 | ENAS_ESM_Context_Info | — |
| 0x1dc01 | 0x7700 | CM_SYSTEM_SERVICE_INFO | — |
| 0x5c00d | 0x17003 | EL1_UL_Throughput (1 с): бит/с, BLER, iBLER | 1.20 |
| 0x5c01d | 0x17007 | EL1_MIMO_PDSCH_Throughput0 (1 с, по несущей): бит/с, BLER, iBLER, TB | 1.20 |
| 0x5c021 | 0x17008 | EL1_MIMO_PDSCH_Throughput1 (кодовое слово 1) | 1.20 |
| 0x5c215 | 0x17085 | EL2_MAC_UL_TX_Statistics (100 мс): гранты, BSR, байты гранта, ожидающие данные | — |
| 0x5c229 | 0x1708a | EL2_RLC_UL_Stats | RLC на передаче: повторы, NACK, STATUS (1.42; до этого считалось HARQ) |
| 0x5c239 | 0x1708e | EL2_PDCP_UL_Stats | исходящие пакеты по каналам |
| 0x5c241/0x5c245 | 0x17090/0x17091 | EL2_IP_Throughput_DL/UL | скорость |
| 0x5c401 | 0x17100 | ERRC_Serving_Cell_Info | сота |
| 0x5c405 | 0x17101 | ERRC_MEAS_Result_Info | измерения |
| 0x5c415 | 0x17105 | ERRC_CA_Config_Info | CA |
| 0x5c425 | 0x17109 | ERRC_IR_NR_Meas_Result_Info | — |
| 0x6435d | 0x190d7 | NL2_PDCP_UL_Stats | — |

Нужные, но **не включённые** штатным фильтром: EL2_MAC_Timing_Advance_Event 0x7588 (поток 0x1d621: команда TA MAC CE,
SFN/подкадр), EL1_RACH_Information 0x7006, EL2_MAC_RACH_Attempt_Event 0x7581, EL2_MAC_DL/UL_Transport_Block 0x7083/0x7084
(размер DL TB / UL grant в байтах, без прямых полей MCS и PRB), EL1_TX_PDpower_Report 0x7019, EL1_Physical_Configuration 0x7018. Полный фильтр (PLS_PS_ONLY) набор ICD
не меняет. Включаются битовой картой ICD в фильтре (см. `tools/mddb_tool.py filters`): бит n группы g → код (g << 8) | n.

> Поправка 2.49: с командами ICD+ эти коды приходят, но родными записями `0x11`/`0x20`, а не в `0xd673` ([подробно](lte-249-native-icd.md)).

## Как включить (1.22, ICD+)

NSG пишет команды ICD в PTY emdlogger во время записи (`DialogMediatek::setFilterRange`). Полезная нагрузка:
`03 00 <kind> <lo u16 LE> <hi u16 LE> <битовая карта ceil((hi-lo+1)/8) байт, бит i = код lo+i>` внутри кадра
`ac ca ef 10 | len u32 | 10 a0 00 00 | (0x10ef6abc ^ len) | 17 08 00 00 ac db cf e5 | 12 <len-8> 00 00 00 00 07 00 | 12 <len-8> 07 00`.
Radio Lab с ICD+ отправляет блоки ICD пресета Default из полного фильтра. Команда задаёт весь диапазон: коды, которых нет
в карте, выключаются, поэтому карта должна включать и штатный набор.
