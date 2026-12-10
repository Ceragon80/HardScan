# План: Radio Lab с экранами как у NSG

Цель: показывать на телефоне с модемом MTK те же параметры, что NSG (Network Signal Guru) на этом же телефоне.
Скриншоты NSG 4.6.31 сделаны 09.12.2026 на том же устройстве. На них есть сообщения сигнализации LTE (MIB, SIB1, SIB2,
SIB5, RRC Reconfiguration, Measurement Report) и GSM RR. Значит, модем умеет их отдавать. Штатный фильтр emdlogger их
не включает, полный фильтр (PLS + ICD) тоже: проверено записью 1796850050382.

## Что есть и чего нет, по экранам NSG

Обозначения: ✅ уже декодируется, 🟡 частично или не подтверждено, ❌ нет данных, 🔒 нужны сообщения в эфире (OTA).

### LTE
| Экран NSG | Поле | Статус | Источник у нас |
|---|---|---|---|
| Шапка | EARFCN, PCI, RSRP, SINR, PLMN, Band, TAC, ECellID (eNB/cell) | ✅ | ICD 0x415f, 0x5c401, MIPC |
| Cell Graphing | RSRP, RSSI, SINR по времени, PUSCH TxPower | ✅ / 🟡 мощность | 0x415f; мощность только PHR 0x1d401 и DMF |
| RACH Analysis | RRC State, причина подключения | ✅ | ICD 0x1d809 |
| RACH Analysis | C-RNTI, RA-RNTI, начальная мощность, max preambles, шаг, повторы, access delay, тип, результат, CR timer | ❌ / 🔒 | параметры из SIB2; повторы и задержку искать в ICD/DMF |
| LTE MIMO | RSSI / SINR / RSRP по антеннам | ✅ | 0x415f |
| LTE MIMO | RSRQ по антеннам | ❌ | — |
| CA Matrix DL | скорость, CQI, rank, TM | ✅ | 0x5c241, 0x415f |
| CA Matrix DL | RB, MCS, модуляция, BLER, скорость по кодовым словам | 🟡 | DMF `lte_dl_mcs_*`, BLER не подтверждён |
| CA Matrix UL | скорость, ReTx (NACK) | ✅ | 0x5c229, 0x5c215 |
| CA Matrix UL | RB, MCS, модуляция, TxPower PUSCH/PUCCH | ❌ | искать в ICD/DMF под нагрузкой |
| MIMO Spatial | Rank, TM, доли rank | ✅ (доли считать) | 0x415f |
| MIMO Spatial | PMI | ❌ | — |
| Cell Table | обслуживающая и соседи RSRP/RSRQ | ✅ | 0x5c405 |
| Cell Configurations | Duplex, Band, PCI, EARFCN/частота, полоса, eNB/Cell, APN | ✅ | 0x5c401/0x5c415, 0x1da01 |
| Cell Configurations | MME Group/Code, TMSI | — | идентификаторы абонента: не пишем (приватность) |
| Cell Configurations | AMBR, P-CSCF | ❌ / 🔒 | NAS/IMS |
| Dedicated Mode | CP, доли QPSK/16/64/256QAM DL/UL, RB по времени | ❌ | из MCS DL/UL |
| Signaling | список RRC-сообщений, SIB | 🔒 | нужен OTA |
| Events | события A1–A6/B1/B2 из настроек, хэндоверы, RRC | ✅ | 0x1d859, 0x1d81d, 0x1d809 |
| Events | Attach/Detach/TAU (NAS) | ❌ / 🔒 | NAS |

### GSM
| Экран NSG | Поле | Статус | Источник у нас |
|---|---|---|---|
| Шапка | ARFCN, BSIC, RxLev, PLMN, LAC, CellID | ✅ | 0x803, 0x1395, MIPC |
| Шапка | C/I | ❌ | искать в L1 GSM |
| Cell Table | ARFCN, BSIC, RxLev, C1, C2 | ✅ (C2 без таймера штрафа) | 0x803, SI3/SI4 |
| Cell Configurations | Band, Qsearch_I, CRH, RxLev Access Min, Penalty Time, CRO, CBA, NECI, T3212 | ✅ (0.99) | SI3, SI2quater |
| Cell Configurations | T3168, T3192 | ❌ | SI13 GPRS Cell Options: добавить |
| RACH Analysis | Max TxPower, Max Retrans, Tx Integer, Reestablish, CCCH Config, BS_AG_BLKS_RES, BS_PA_MFRMS | ✅ (0.99) | SI3 |
| RACH Analysis | Page Mode, Establish Cause | ❌ | Paging Request / Channel Request: добавить |
| Dedicated Mode | канал, TS, подканал, hopping, HSN, MAIO, кодек, TA, RxLev/RxQual Full/Sub | ✅ | GSM RR (assignment, SI5/6, отчёты) |
| Dedicated Mode | RLT current/max, MS TxPower, Ciphering | 🟡 | RLT max из SI6; TxPower из SACCH L1; Ciphering Mode Command |
| Signaling | список RR/MM/CC сообщений | 🟡 | всё декодируется, нет экрана-списка |
| Events | LAU, Attach, PDP, вызовы | 🟡 | MM и звонки есть; GMM/SM (Attach/PDP) добавить |
| GPRS Data Metrics, PDP Context | RLC/LLC, CS, TS, QoS | ❌ | GPRS RLC/MAC, SM |

**Расхождение с NSG по SI3 соты 45 (CID 35397).** Сырые байты `c8 00 28 53 a5 41 78 00 00` по TS 44.018 дают
BS_PA_MFRMS 2, Max Retrans 2 и Tx-integer 32. NSG показывает 9, 1 и 17. Остальные поля совпадают. Пока верим разбору
по стандарту.

## Последовательность работ

1. **Доступ к OTA (главный блокер для 🔒).** Без него нельзя получить SIB, RRC, NAS и список сигнализации LTE.
   - Опыт A: запустить запись NSG, не останавливая её запустить замер Radio Lab и посмотреть, появятся ли сообщения в эфире
     в нашем потоке. Если NSG сам переключает фильтр модема, мы их увидим.
   - Опыт B: узнать, какой фильтр ставит NSG. Нужно посмотреть файлы `/data/mdlog`, `/data/debuglogger`, каталог данных
     NSG и `getprop | grep mdlog` во время работы NSG. Приложение может собрать это само (кнопка «Диагностика»).
   - Найти формат записи OTA в потоке (вероятно, отдельный тип записи или сообщение с ASN.1 внутри) и тип канала
     (BCCH-DL-SCH, DL-DCCH, UL-DCCH).
2. **Декодер LTE RRC (ASN.1 UPER)** для нужного набора: MIB, SIB1 (PLMN-список MOCN, TAC, cellId, q-RxLevMin),
   SIB2 (параметры RACH, мощность), SIB3/5/6/7 (пороги перевыбора, в том числе LTE→2G), RRC Reconfiguration
   (measConfig, SCell), Measurement Report. Пишется руками, по полям: генератор целиком не нужен.
3. **Экраны в стиле NSG** в приложении: страницы, которые листаются (LTE: шапка, Cell Table, MIMO, CA DL/UL, RACH,
   Config, Signaling, Events; GSM: шапка, Cell Table, Config, RACH, Dedicated, Signaling, Events) вместо одной
   текстовой сводки. Данные для большинства полей уже есть.
4. **Физический уровень LTE**: MCS/RB/модуляция DL/UL, TxPower PUSCH/PUCCH, BLER. Ищем по ICD и DMF с записью
   под нагрузкой (тест скорости при слабом сигнале).
5. **GSM добивка**: SI13 T3168/T3192, Page Mode, Establish Cause, Ciphering, MS TxPower, GMM/SM (Attach, PDP),
   C/I.
6. **NAS LTE** (Attach/TAU/Detach, AMBR) — после OTA.

Порядок 1 → 3 → 2 → 4 → 5 → 6. Пока OTA ищется, делаются экраны на уже имеющихся данных.

## Обновление 1.02
Шаг 1 (доступ к OTA) выполнен: сообщения эфира есть со штатным фильтром в трассах типа 1. SIB1/MIB разбираются.
Следующий шаг — шаг 2 (декодер LTE RRC: SIB2/3/5/7, Reconfiguration, Measurement Report).

## Обновление 1.03
Шаг 2, первая часть: SIB2 (RACH, мощность, таймеры), SIB3–SIB7 (перевыбор, соседи, 3G, 2G) разобраны. Осталось: RRC Reconfiguration, Measurement Report.

## Обновление 1.04–1.05
Шаг 2 выполнен: RRC Release (перенаправление, приоритеты), Reconfiguration (measConfig, хэндовер, DRX), Measurement Report.
Осталось из RRC: physicalConfigDedicated (CQI/SR/SRS), список SCell r10. Следующий шаг — 3 (экраны в стиле NSG).

## Обновление 1.06
Шаг 3, первая версия: вкладки LTE соты, Сота LTE, RACH/RRC, Измерения, CA/MIMO, Сигнализация, События, GSM (текстом). Графиков пока нет.
