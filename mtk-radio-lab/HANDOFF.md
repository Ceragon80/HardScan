# Radio Lab 2 (MTK Radio Lab) — текущее состояние и как продолжить

Состояние на версию **1.06** (ветка `ccr-3f116f09-h69jpk`). Файл нужен, чтобы продолжить работу
в новом чате без потери контекста. Подробная история находок по версиям — в `README.md` (разделы 0.5x–0.84),
таблица «что декодируется / что осталось» — в `docs/Radio_Lab_decoding_status.xlsx`.

## 1. Что это и цель

- Android-приложение `dev.hardscan.radio.lab2` («Radio Lab 2») для POCO X6 Pro (MediaTek Dimensity 8300, root через KernelSU).
- Цель: вытащить из диагностического потока модема MTK все полезные радиоданные и показывать их как NSG / Cellular-Pro:
  обслуживающая сота, сигнал, несущие, соседи, скорость, события (хэндоверы, RRC, звонки), 2G во время звонка.
- Поток берётся нативным помощником (`native/session.c`) от emdlogger/mdlogger с root; приложение разбирает его на лету
  (`DmfTrace` → `L1CellScan` → декодеры) и пишет журнал `live-*.jsonl` и сырой поток `raw-*.bin.gz`.

## 2. Правила работы (от владельца)

- Работать только в ветке `ccr-3f116f09-h69jpk`. Ветку `mtk-radio-lab` не трогать (в ней работает другой ИИ).
- APK собирает GitHub Actions (workflow «MTK Radio Lab APK») на каждый push; локально не собирать.
  Ссылка на APK: `https://github.com/ceragon80/hardscan/actions/runs/<run_id>/artifacts/<artifact_id>`
  На каждый push идут ДВА workflow: «MTK Radio Lab APK» (нужный, артефакт `MTK-Radio-Lab`) и «Android» (другое
  приложение HardScan, артефакт `HardScan-debug`). Брать run только с `name == "MTK Radio Lab APK"`:
  `gh api "repos/ceragon80/hardscan/actions/runs?branch=ccr-3f116f09-h69jpk&head_sha=<sha>" --jq '.workflow_runs[] | select(.name=="MTK Radio Lab APK") | .id'`,
  затем `.../runs/<id>/artifacts` и проверить, что артефакт называется `MTK-Radio-Lab`.
  (В 0.83 и 0.84 по ошибке были выданы ссылки на `HardScan-debug`.)
- Ключи подписи из `/home/user/HardScan/signing/` никогда не коммитить и не показывать.
- Декомпиляция прошивки/приложений MTK разрешена владельцем.
- Pull request не создавать, если не попросят.
- Отвечать по-русски. Если лимит кончился — после сброса продолжать самостоятельно до завершения.
- Перед каждым релизом: поднять `versionCode`/`versionName` в `AndroidManifest.xml` и номер в первой строке `README.md`,
  дописать раздел версии в `README.md`, проверить декодеры офлайн на записях (раздел 5), commit + push, дождаться CI.
- В сборке CI используется `android-35/android.jar`: скрытые API (`getRegistrationState` и т. п.) не компилируются.

## 3. Что достигнуто (кратко)

Полный список со статусами проверки — `docs/Radio_Lab_decoding_status.xlsx` (37 параметров, 28 подтверждены).

**LTE (ICD-записи модема в сообщении 0xd673, поток 0x00; SIM1 = dst 0x3b0, SIM2 = 0x3b1, код SIM2 = код SIM1 + 1):**
- 0x415f — несущие CA, RSRP/RSRQ/SINR, по антеннам, CQI/RI/TM.
- 0x5c401 — идентичность соты (диапазон, EARFCN, PCI, PLMN, TAC, ECI, полоса); все 0xff = освобождение соединения.
- 0x5c415 — конфигурация CA. 0x5c241/0x5c245 — скорость DL/UL. 0x1da01 — APN.
- 0x5c405/0x5c406 — отчёт измерений (обслуживающая, соседи своей и других частот, RSRP/RSRQ/SINR).
- 0x1d859 — события измерений A1–A6. 0x1d81d — хэндовер (с длительностью). 0x1d809 — состояния RRC.
- 0x5c229 — UL HARQ по радиоканалам; 0x5c215 — гранты UL и буфер; 0x5c239 — UL пакеты по радиоканалам.
- 0x1d401 — запас мощности PHR; 0x1d631 — радиоканалы SRB/DRB.
- Часы модема: записи типа 5 (16 байт), 15625 тиков/с.
- L1: трасса сот EL1, DSP-сводка; DMF-поля (MCS, BLER и др. в кодах MTK).

**MIPC (копии сообщений модем → Android, `ttyCMIPC`, магия `84 19 54 24`):** сигнал (LTE и GSM), физические каналы,
регистрация (0x408), события звонка (0x4901), информация о звонке (0x4902). Идентификаторы сот в списках сот затёрты.

**GSM во время звонка (сообщения L3 TS 44.018 открытым текстом во внутреннем потоке):** отчёты измерений
(RxLev/RxQual FULL/SUB, соседи с BSIC и ARFCN), SI5/SI5bis/SI5ter, SI6, хэндовер, назначение канала и кодек AMR, TA.

**Приложение:** сводка как в NSG вверху экрана (`RadioOverview`), журнал событий (`RadioEvents`), отчёт о звонке
(`call_report`, `csfb_return`), голосовой канал VoLTE (`lte_voice_bearer`), сота GSM от Android (`AndroidGsmCell`,
диагностика `gsm_probe`), выбор длительности замера 30 с / 2 / 5 / 10 мин, служба переднего плана (запись не
обрывается при звонке), переключатель фильтра модема (штатный / полный, с копией), автозапрос разрешений.

**Важно установлено:**
- ICD приходит и со штатным фильтром модема; полный фильтр добавляет только MIPC.
- Android замораживает фоновое приложение → нужна служба переднего плана (сделано в 0.76).
- getAllCellInfo отдаёт соты обеих SIM вместе — сота GSM берётся только для SIM с голосом в 2G (0.83).

## 4. Карта кода (`src/dev/hardscan/radio/`)

| Файл | Что делает |
|---|---|
| `RadioActivity` | экран, кнопки, разрешения, выбор длительности, фильтр модема |
| `LiveSession` | запуск помощника, чтение потока, сборка текста экрана, итоги сеанса |
| `CaptureService` | служба переднего плана на время замера |
| `DmfTrace` | разбор потока DMF, вызов `L1CellScan`, flush декодеров в журнал |
| `L1CellScan` | разбор записей потока 0x00, раздаёт их `MipcScan`, `NeighborScan`, `IcdScan`, `GsmRrScan`, часы модема |
| `IcdScan` | все LTE-коды ICD, голосовой канал, сводка и подробный блок |
| `MipcScan` | MIPC: сигнал, каналы, регистрация, звонки, отчёт о звонке |
| `GsmRrScan` | GSM L3 во время звонка и MM (регистрация, без записи идентификаторов) |
| `GsmIdleScan` | GSM в простое: BCCH/CCCH (0x1395; канал 5 BCCH, 7 расширенный BCCH, 8/9 PCH/AGCH), перевыбор по 0x803, RxLev (0x1523), список BA (0x1520), отчёт 0x803 (BSIC, CID), C1/C2 |
| `RatTransitions` | Переходы 2G ↔ LTE в простое (`rat_transition`): уровни, сеть, проверка по SI2quater |
| `GsmSysInfo` | Разбор SI2quater (CSN.1, соседи LTE/UTRAN, приоритеты) и SI13 (GPRS); списки частот SI1/SI2 — через `GsmRrScan.frequencies` |
| `RadioOverview`, `RadioEvents` | сводка NSG-стиля и журнал событий |
| `AndroidGsmCell`, `AndroidDataCell`, `AndroidLteBandwidth` | данные Android для сверки |
| `ModemFilter` | установка/возврат фильтра emdlogger (`assets/catcher_filter_PLS_ICD.bin`) |
| `RawTee` | запись сырого потока (полностью первые 16/64 МБ, дальше только поток 0x00) |
| `native/session.c` | помощник с root, аргумент — длительность в секундах |

## 5. Как проверять офлайн (без телефона)

Записи от владельца приходят как `live-*.jsonl` и `raw-*.bin.gz`. Декодеры проверяются прогоном raw через тот же код:

```
ANDROID_ALL=/path/android-all.jar sh tools/offline/run.sh raw-XXXX.bin.gz out.jsonl
```
`android-all.jar` — полный android.jar (например, из Robolectric). Харнесс `tools/offline/LiveRaw.java` печатает сводку
и подробные блоки и пишет строки журнала. Python-скрипты для поиска форматов (`tools/offline/py/`) работают с
распакованным raw (`zcat raw.bin.gz > raw.bin`): `t0.recs()` — записи потока 0x00, `cmp.streams()` — разбор по потокам,
`icdsurvey.py raw.bin` — счётчики кодов ICD, `c239.py raw.bin 0x5c239` — дамп кода и корреляция с DL/UL скоростью.

Записи этого чата в новом чате будут недоступны — попросить владельца прислать нужные заново. Полезные:
| Запись | Что в ней |
|---|---|
| 1796793568284, 1796794079171 | SIM1 данные, агрегация, тест скорости (загрузка, затем отдача) |
| 1796796152035, 1796796197808 | движение: хэндоверы, RLF, перевыборы |
| 1796811252820, 1796813587045, 1796831436515 | VoLTE-звонки (SIM2) |
| 1796813113582, 1796813512168, 1796832728635 | CSFB-звонки в 2G (SIM1), в последней — хэндовер GSM и 55 с разговора |
| 1796834078903 | входящий CSFB (SIM1), два хэндовера GSM, 45 с разговора |
| 1796834235003 | входящий VoLTE (SIM2), хэндовер LTE при ответе |
| 1796837839202 | 0.85 на телефоне: входящий CSFB, кодек AMR-WB в GSM, слабый сигнал |
| 1796839467224 | обе SIM в GSM в простое: SI, пейджинг, список BA, перевыбор 89 → 585 |
| 1796839289462 | тест скорости при плохом покрытии (RSRP −115, SINR −1) |
| 1796842013410 | 0.87 на телефоне: 2G в простое, перевыборы SIM1 |
| 1796842165133 | на ходу (SIM1 — MVNO Т-Мобайл через МТС и Билайн): 9 хэндоверов (пинг-понг B3 ↔ B38), 20 неудач RRC, отказ в регистрации 2G (причина 11) |

## 6. Что делать дальше (по приоритету)

1. 0.88 проверить на телефоне (пинг-понг, серии неудач RRC, MM). GSM в простое на телефоне работает (0.87).
2. **LTE DL качество:** найти BLER/HARQ DL, MCS/модуляцию/PRB по несущим (кандидаты 0x5c01d/0x5c021, поля DMF).
3. **LTE UL:** мощность передатчика, MCS/PRB UL (кандидаты 0x1d64d, DMF `lte_power[]`).
4. **Сигнализация:** RRC/NAS в эфире — проверить, есть ли они с полным фильтром (кнопка «Фильтр модема»).
5. **GSM:** разобрать CC (SETUP с кодеками, DISCONNECT с причиной) — сообщения уже найдены (0x153a, 0x1764, 0x23f6);
   range-форматы списка частот проверить на записи из другой сети; в простое — таймер штрафа для C2,
   UTRAN-часть SI2quater подробно. (SI1/SI2/SI2bis/SI2ter/SI2quater/SI13 разобраны в 0.91, класс `GsmSysInfo`.)
6. **VoLTE:** кодек и потери RTP, SIP, QCI радиоканала (неразобранные поля 0x1d631).
8. WCDMA и 5G NR — в записях не встречались; нужны записи в таких сетях.

Полный список с источниками и приоритетами — лист «Осталось найти» в `docs/Radio_Lab_decoding_status.xlsx`.

## 7. Неизвестные коды ICD (для справки)

0x1d64d (≈44/с, номер кадра/подкадра, смысл неизвестен), 0x1dc01 (после перевыбора, почти постоянен), 0x5c425
(почти пустой), 0x5c01d/0x5c021/0x5c00d (малые, связаны со скоростью), 0x6435d (постоянный), причина 0x08 у
состояния IDLE в 0x1d809.

- Сети: МТС и Билайн делят LTE (MOCN): первая PLMN соты в 0x5c401 ≠ сеть регистрации. SIM1 — MVNO Тинькофф на Билайне; 2G МТС её не пускает (причина 11).

- **Полный фильтр не держится (0.97).** В двух записях после «Установить полный» фильтр был штатным. 0.97 проверяет md5
  после перезапуска emdlogger и пишет `mtk.live.modem_filter_install`. Если emdlogger подменяет файл — искать, откуда он
  берёт фильтр (getprop, /vendor/etc/mdlog, настройки EngineerMode), и ставить туда или запускать захват без перезапуска.
- **0.98:** emdlogger при старте сам кладёт штатный фильтр из образа модема (`restore_image_from_pt`). Полный фильтр
  ставится без перезапуска; проверять по `modem_filter=full` и `mipc_messages` в итогах. Если не подействует —
  смотреть поток `thrDetectFilter` и пути `/data/mdlog/catcher_filter_%s_%s.bin`, `mdlog1_customize_config` в emdlogger.
- **Полный фильтр проверен (запись 1796850050382):** ставится в 0.98 и действует, но LTE RRC в эфире (SIB1/3/7) не даёт.
  Пороги LTE→2G и список PLMN MOCN из журнала модема не получить; работать со штатным фильтром.
- **Цель дальше — экраны как у NSG.** План и таблица соответствия полей NSG — `docs/NSG_parity_plan.md`.
  Порядок: 1) доступ к OTA (снимок «Диагностика» при работающем NSG, замер Radio Lab параллельно с NSG);
  3) экраны-страницы на имеющихся данных; 2) декодер LTE RRC (MIB/SIB1/2/3/5/7, Reconfiguration, MeasReport);
  4) MCS/RB/TxPower; 5) добивка GSM (SI13 T3168/T3192, Page mode, ciphering, GMM/SM); 6) NAS LTE.
- **NSG и OTA (1.00):** NSG работает через сокет emdlogger (не открывает ccci сам), одновременно с нашим замером нельзя.
  Ключ к фильтру NSG — `filter_history` в /data/mdlog и /data/debuglogger/mdlog1_config; ждём папку «Диагностики» 1.00,
  снятую при работающем NSG.

## OTA (1.02)
Сообщения эфира LTE/NAS/GSM найдены в трассах типа 1 со штатным фильтром (см. README «1.02»). Декодер — `OtaScan.java`.
Сделано: имена сообщений, MIB (полоса), SIB1 (PLMN/MOCN, TAC, cellId, q-RxLevMin, P-Max, band, schedulingInfo).
Дальше: SIB2 (RACH, мощность), SIB3/5/6/7 (пороги перевыбора, в т.ч. LTE→2G), RRC Reconfiguration (measConfig, SCell),
Measurement Report, NAS (без идентификаторов), затем экраны в стиле NSG (docs/NSG_parity_plan.md).

## SIB2–SIB7 (1.03)
`LteSib.java`: SIB2–SIB7 разобраны полностью (см. README «1.03»). Правило LTE→2G по SIB1/SIB3/SIB7 хранится по соте и попадает в `rat_transition`.
Дальше: RRC Reconfiguration (measConfig, SCell, DRX), Measurement Report, затем экраны в стиле NSG.

## RRC Release (1.04)
`LteRrc.java`: RRC Connection Release (перенаправление, приоритеты, соты v920). Уход LTE→2G в 1796876468626 — перенаправление сети.
Причины NAS Reject в строках `ota`. Дальше: RRC Reconfiguration (measConfig, SCell, DRX) и Measurement Report.

## Reconfiguration / Measurement Report (1.05)
`LteMeas.java`: measConfig (A1–A6, B1/B2), хэндовер, SRB/DRB, DRX/MAC; Measurement Report с событием по measId.
Не разобрано: SPS, physicalConfigDedicated, SCell-лист r10 (в nonCriticalExtension), SIB8+, CDMA. Офлайн hex: `-Dota.debug=1`.
Дальше: экраны в стиле NSG (docs/NSG_parity_plan.md, шаг 3).

## Вкладки NSG (1.06)
`NsgPages.java` собирает страницы из IcdScan (cellPage, mimoPage, rrcStats), OtaScan (configPage, rrcPage, measPage, signalling), событий и GSM.
`RadioActivity`: ряд кнопок-вкладок, `livePage`, `showPage()`. Офлайн-харнесс печатает страницы (`=== PAGE …`).
Дальше: physicalConfigDedicated (CQI/SR/SRS), SCell r10, MCS/RB/мощность PUSCH, графики.

### 1.09 · Физический уровень из RRC, SCell, сохранённые SIB

1. **PhysicalConfigDedicated** (36.331) из RRC Connection Setup и Reconfiguration: P-A PDSCH; мощность UL (P0-UE PUSCH/PUCCH,
   ΔMCS, накопление TPC, P_SRS offset, фильтр); CQI (апериодический режим rm12…rm31, периодический wideband/subband с периодом
   по cqi-pmi-ConfigIndex, RI, ACK/NACK+CQI); SRS (полоса, период по srs-ConfigIndex); TM (Rel-8 и antennaInfo-r10 из расширения);
   SR (период по sr-ConfigIndex, dsr-TransMax). Основные настройки приходят в RRC Connection Setup (DL-CCCH), теперь он разбирается.
   Примеры: Билайн 3623 — TM4, CQI wideband 80 мс, SR 10 мс; МегаФон — TM1/TM4, CQI 40 мс, SR 10 мс, P-A −3 дБ.
2. **SCell (sCellToAddModList-r10 / ToReleaseList)** из nonCriticalExtension v1020: индекс, EARFCN/PCI, полоса, число портов, TDD.
   Совпало с ICD: 3250/464, 3250/319, 3250/183 (B7), 38100/409 (B38 TDD). Выделенная часть SCell (PhysicalConfigDedicatedSCell)
   не разбирается — после неё сообщение помечается partial, это ожидаемо. SPS-Config не разбирается.
3. **Сохранённые SIB** (`SibCache`, файл `radiolab_sib_cache.bin` в каталоге приложения): SIB1–SIB7 по соте «earfcn/pci» и
   SI2quater 2G по «mcc-mnc/lac/ci» переживают перезапуск приложения. Вкладка «Сота LTE» показывает SIB текущей PCell из
   сохранённых с датой чтения; проверка PL = RS − RSRP и правило LTE→2G берут данные оттуда, если в записи SIB не читались.
   В журнале строка `mtk.live.sib_cache` с числом сохранённых сот.

### 1.08 · По записи 1.06 (1796879150277)

- Запись: SIM1 Билайн, установление RRC 1724/52, межчастотный HO 1724/52 → 3623/328 (54 мс), далее край покрытия
  (RSRP −121, PL 133–139, PUSCH 23 дБм у предела, PHR −23, MCS DL ≈ 2, BLER UL ≈ 33 %). SIM2 МегаФон 200/93 в простое.
- Сеть запросила CGI соты 3250/269 (ANR): телефон прочитал её SIB1/MIB и отправил отчёт CGI.
- A2/A5 с порогом −43 дБм (верх шкалы RSRP, range 97): A2 и первый порог A5 выполняются всегда (A5 работает как A4), A1 — никогда.
  Теперь подписывается «(макс. шкалы)».
- Отчёты A3 с measId 3 (смещение −12.5 дБ, период 5 с) шли десятками: в события теперь попадает один отчёт на measId за 10 с,
  в тексте отчёта виден measId («MR A3 #3»).
- Вкладка «Сота LTE» предупреждает, если показанные SIB относятся не к текущей PCell.

### 1.07 · Мощность передатчика и MCS

Новая вкладка «Мощность/MCS» (окно 5 с, трасса DMF SIM данных + PHR из ICD 0x1d401 обеих SIM):
- `lte_power[0]` — мощность PUSCH, дБм; `lte_pathloss[0]` — потери, дБ. Проверено: PL ≈ RS(SIB2) − RSRP в пределах ~2 дБ
  (PL 127 при RSRP −111, 133 при −116, 138 при −120); Tx 21–23 дБм при PHR −15…−20, P0 + α·PL ≫ Pcmax 23.
- `lte_power` / `lte_pathloss` без индекса — накопленные суммы, не выводятся.
- `pwr_lte` (15…25) — мощность неизвестного канала, показывается как есть.
- MCS DL (`lte_dl_mcs`) с долями модуляции по таблице 64QAM (включение 256QAM из журнала не видно), CQI, RI, BLER DL/UL (код ≈ %), грант UL, число Tx антенн.
- Строка журнала `mtk.live.lte_power_mcs` раз в 5 с.
- SIB2: в `OtaScan.CellSi` сохраняются referenceSignalPower, p0-NominalPUSCH, alpha, P-Max соты: на вкладке проверка PL = RS − RSRP и расчёт P0 + α·PL.
- UL MCS и число RB в потоке не найдены.

