# 2.64 · Анализ сигнализации и полный разбор NAS

## Страница Signaling Analysis

`SignalFlow` связывает запрос с ответом отдельно по SIM и сети. Время — по меткам модема (64 мкс), которые стоят в потоке перед сообщением (`OtaScan.tick`), а не по приходу данных.

- 4G: RRC Connection, Reestablishment, Reconfiguration, Handover, Security Mode, UE Capability.
- EPS: Attach, TAU, Service Request, Authentication, Security Mode, PDN Connectivity, bearer (default, dedicated, modification, deactivation).
- 3G: RRC Connection, Cell Update, Radio Bearer, Physical/Transport Channel, Active Set Update, Security Mode.
- 2G и MM: Assignment, Handover, Location Updating, GPRS Attach, Routing Area Update, Authentication, PDP.
- 5G: RRC Setup/Resume/Reconfiguration/Reestablishment, Registration, Service Request, PDU Session. На записи 5G не проверено.

Правила:
- «Без ответа» — ответа нет дольше предела для процедуры либо запрос повторён. Сообщение могло и не попасть в поток, поэтому это повод посмотреть Signaling, а не доказательство сбоя.
- RRC Connection завершается ответом сети (Setup): в пяти старых записях «Setup Complete» телефона в поток не попал.
- Service Request завершается первым RRC Connection Reconfiguration Complete: своего ответа у сети нет.
- Время процедур, которые начинает сеть (Security Mode, Capability, bearer), — время реакции телефона.
- Перенастройки RRC считаются, но поштучно не записываются.

Журнал: `signal_procedure` (`net`, `name`, `result` ok/fail/silent, `ms`, `cause`), без идентификаторов.

## Полный разбор NAS

`NasTree` читает `assets/nas.txt` — состав 183 сообщений TS 24.301 и TS 24.008; генератор `tools/nas_schema.py` (pycrate). Расшифрованы идентификаторы, списки зон, таймеры, причины, возможности и алгоритмы защиты, QoS и AMBR, APN и адреса, PCO (DNS, P-CSCF, MTU), TFT, имя и время сети. Остальное показывается байтами. Только на экране; IMEI, номера телефонов, текст SMS, пароли и ответы аутентификации не показываются.

Проверка: 157 разных сообщений из 15 записей. 130 из 133 сравниваемых совпали с pycrate по составу полей и обратной сборке; 22 — короткий Service Request (отдельный формат), 2 pycrate сам не разобрал. В трёх расхождениях: в двух число полей то же, но pycrate собирает не те же байты; третье — Detach Request сети, прочитанный сравнением как запрос телефона.

## Исправлено

- Причина отказа ESM (PDN Connectivity Reject и другие) читалась не из того байта и по таблице EMM.
- MM Information называлась «MM Status»; у Modify PDP Context было перепутано направление; добавлены Assignment Failure и Handover Failure 2G.
- Detach Request телефона показывался как сообщение сети.
