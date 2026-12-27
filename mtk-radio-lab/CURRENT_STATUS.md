# Radio Lab 2 — актуальная передача проекта (27.12.2026)

Этот файл — **отправная точка для нового чата**. История 0.x–1.99 с деталями находится в [HANDOFF.md](HANDOFF.md) и [README.md](README.md); если старые пункты противоречат этому файлу, руководствоваться актуальным состоянием и исходным кодом, а не старой версией текста. Не удалять прежние находки.

## 1. Где находится проект и последняя проверенная сборка

- GitHub: [Ceragon80/HardScan](https://github.com/Ceragon80/HardScan), ветка **radio-lab**, каталог `mtk-radio-lab/`. Не путать с отдельным инвентаризационным Android-приложением в корне репозитория.
- Radio Lab 2, пакет `dev.hardscan.radio.lab2`. Последняя проверенная версия **3.52**, versionCode 352. Релизный код: [48c4eb933e5013b864990f24550e68cbb0b17739](https://github.com/Ceragon80/HardScan/commit/48c4eb933e5013b864990f24550e68cbb0b17739). Документационные коммиты после него не означают новый APK.
- [Успешная сборка GitHub Actions 52109693151](https://github.com/Ceragon80/HardScan/actions/runs/52109693151), [подписанный ZIP с APK, артефакт 17976392938](https://github.com/Ceragon80/HardScan/actions/runs/52109693151/artifacts/17976392938).
- SHA-256 ZIP: `9794970641340644a4ed9ef678b8aaa4d216a61cb27868e78b51350b2d8aad03`; APK: `8af9177b209ebd76b7c833d8f6dea1da229fb55225d5f0922cd6382a232b8c03`; сертификат: `4302c31322dc5b77173d7cc863df60b24dc408b58b0335dda081985f28efa458`, прежний. CI сам сверяет сертификат и версию. 19 Java-наборов прошли в CI и локально, native-сценарии — в CI. Для 2.18 повторены два сырых архива (1797798729851 и 1797795888509), число строк каждого вида прежнее, кроме служебного `ul_frame_probe`: он меняется и между прогонами одной версии; четыре архива повторялись для 2.13 ([проверка](docs/lte-213-link-failures.md)). Установка на телефон не подтверждена.
- Предыдущая версия 3.51: [сборка 52104982179](https://github.com/Ceragon80/HardScan/actions/runs/52104982179), SHA-256 APK `d7e762d8111796bd07a4775b7ef48d51ce1a17dee43d28bb6d1b0ff997bb1f06`.
- Предыдущая версия 3.50: [сборка 52101741158](https://github.com/Ceragon80/HardScan/actions/runs/52101741158), SHA-256 APK `2f0724f09e9ec53b7d82a2af67a1cf54608faad25f43995e66f7fb873a86cea3`.
- Предыдущая версия 3.49: [сборка 52099634679](https://github.com/Ceragon80/HardScan/actions/runs/52099634679), SHA-256 APK `7505b72873b543676004460581cdabc34b926cd1ff731b774287c028a9d53833`.
- Предыдущая версия 3.48: [сборка 52097767899](https://github.com/Ceragon80/HardScan/actions/runs/52097767899), SHA-256 APK `a70d88d229a156ff60a76abf269e0cf6ed68e43bc6710b3f174fb727ca52e0d7`.
- Предыдущая версия 3.47: [сборка 52094265093](https://github.com/Ceragon80/HardScan/actions/runs/52094265093), SHA-256 APK `649a773a30430e40557045ddf8e40f13e656da11e4fbdddd1071761edbe2eade`.
- Предыдущая версия 3.46: [сборка 52086843907](https://github.com/Ceragon80/HardScan/actions/runs/52086843907), SHA-256 APK `988405e1ad722d25f8d6a7076b72e4681d92df96b497fb10a0949eb066074423`.
- Предыдущая версия 3.45: [сборка 52085677633](https://github.com/Ceragon80/HardScan/actions/runs/52085677633), SHA-256 APK `a3c6e8a84c3f1bf047498f4e7631490f3500f4464d0c764e407ca52576c62658`.
- Предыдущая версия 3.44: [сборка 52082708552](https://github.com/Ceragon80/HardScan/actions/runs/52082708552), SHA-256 APK `05d0d93300e6d2466a85920ed8f6dd27724240175bc4e414199d0074e76792b5`.
- Предыдущая версия 3.43: [сборка 52081623227](https://github.com/Ceragon80/HardScan/actions/runs/52081623227), SHA-256 APK `febc9c0f59d2a3d3e867df248905b5cb56e86541d0f081842bdaaf99abe908db`.
- Предыдущая версия 3.42: [сборка 52079222063](https://github.com/Ceragon80/HardScan/actions/runs/52079222063), SHA-256 APK `82d09631e2321aed613e25fc09c03d1fd1bdafde148afde5983512fd41c168fb`.
- Предыдущая версия 3.41: [сборка 52076500213](https://github.com/Ceragon80/HardScan/actions/runs/52076500213), SHA-256 APK `7a1c118d55605773d47f77ea37dacf9f5c8d4998343c2a5ec21b30822efddbcd`.
- Предыдущая версия 3.40: [сборка 52075871107](https://github.com/Ceragon80/HardScan/actions/runs/52075871107), SHA-256 APK `2fec8f5d62abeb53644e5e4345a6f8bb8ec002e454763e3d3db87a8809d5c395`.
- Предыдущая версия 3.39: [сборка 52072295667](https://github.com/Ceragon80/HardScan/actions/runs/52072295667), SHA-256 APK `b67bbe474a7510d9dca8ef9365cdcb0117b76f6a0cc1f044afd219c4cbde130e`.
- Предыдущая версия 3.38: [сборка 52071668421](https://github.com/Ceragon80/HardScan/actions/runs/52071668421), SHA-256 APK `1f16416f3cfb895c2ea972f62071d2b19358892be481259659a21b5b85ef50ac`.
- Предыдущая версия 3.37: [сборка 52070991398](https://github.com/Ceragon80/HardScan/actions/runs/52070991398), SHA-256 APK `d86549c204a1b46fd144513beef12bd28405530f4ef332050d692c8ccc927802`.
- Предыдущая версия 3.36: [сборка 52069606243](https://github.com/Ceragon80/HardScan/actions/runs/52069606243), SHA-256 APK `e44fa000c035f84f8387723363bb4ec240b7009addfbafc4515ec8d5f154085a`.
- Предыдущая версия 3.35: [сборка 52068282427](https://github.com/Ceragon80/HardScan/actions/runs/52068282427), SHA-256 APK `b6f3a95667c1cb0b9ded459abf4091a99608b19894510b0bd08f5739849521d8`.
- Предыдущая версия 3.34: [сборка 52067009697](https://github.com/Ceragon80/HardScan/actions/runs/52067009697), SHA-256 APK `24d79a330b007f59ddbfa7bd04be98c7d659ba5df6a4563ce1a49e129d8d452b`.
- Предыдущая версия 3.33: [сборка 52013657234](https://github.com/Ceragon80/HardScan/actions/runs/52013657234), SHA-256 APK `3616c6e081b2c95d8d9ef3e91146b9da764fc83010536c187523ad68e0f57e01`.
- Предыдущая версия 3.32: [сборка 52007179652](https://github.com/Ceragon80/HardScan/actions/runs/52007179652), SHA-256 APK `4450d576484d53acbc08f70863f6d82a72c5efa2789c174518ab50c64e7396d3`.
- Предыдущая версия 3.31: [сборка 52001815432](https://github.com/Ceragon80/HardScan/actions/runs/52001815432), SHA-256 APK `502e794e5e0b6b8cc4cf69c99936a9228b2dc6ee89f44b5f892c419b6b491dbb`.
- Предыдущая версия 3.30: [сборка 51999770634](https://github.com/Ceragon80/HardScan/actions/runs/51999770634), SHA-256 APK `4aebb3450bd5ab9b499b23c8dc10034f594ad0ffbe879e55ab1b55579a87a4bd`.
- Предыдущая версия 3.29: [сборка 51994646746](https://github.com/Ceragon80/HardScan/actions/runs/51994646746), SHA-256 APK `3642f95f3e2289931683d88480af8c6da8815db7b81378fce0ea3ca3d1cf18c4`.
- Предыдущая версия 3.28: [сборка 51990264200](https://github.com/Ceragon80/HardScan/actions/runs/51990264200), SHA-256 APK `5a87b72424c1e8653f4314cc6ac7282e9b6c12ecdde41e5580f2a3aa60ac2013`.
- Предыдущая версия 3.27: [сборка 51987598295](https://github.com/Ceragon80/HardScan/actions/runs/51987598295), SHA-256 APK `21a009b640765c2d12fb039cb891b790035c6d2e0cf93e9af88a8dc41142e327`.
- Предыдущая версия 3.26: [сборка 51984476367](https://github.com/Ceragon80/HardScan/actions/runs/51984476367), SHA-256 APK `939bf9bf9a009da508086b84933bba8241f0998686415d5863c5e7ef04a2af6b`.
- Предыдущая версия 3.25: [сборка 51981673545](https://github.com/Ceragon80/HardScan/actions/runs/51981673545), SHA-256 APK `467016a633a06c9f722a0234f333c4116d264eab76566afcf1caf018aa2139a7`.
- Предыдущая версия 3.24: [сборка 51964731418](https://github.com/Ceragon80/HardScan/actions/runs/51964731418), SHA-256 APK `1b5b0901bf08afb3e324c34751af39bc01c87e1234efe125cece2098207fab4e`.
- Предыдущая версия 3.23: [сборка 51955555929](https://github.com/Ceragon80/HardScan/actions/runs/51955555929), SHA-256 APK `3da93f14b663e0dd624d30e243bfaf94e702163f8cde0d817b51b292e8c1fb19`.
- Предыдущая версия 3.22: [сборка 51954349471](https://github.com/Ceragon80/HardScan/actions/runs/51954349471), SHA-256 APK `b48a58b8b94dd0bc7604296891b2071d486bd2d3ea141a5831169803e37cebd2`.
- Предыдущая версия 3.21: [сборка 51950049651](https://github.com/Ceragon80/HardScan/actions/runs/51950049651), SHA-256 APK `59f6376624433f8afe24d44dce4bdefcb5047151fff197cb70eda5eea5e9cb49`.
- Предыдущая версия 3.20: [сборка 51945245329](https://github.com/Ceragon80/HardScan/actions/runs/51945245329), SHA-256 APK `59de221889e91142fcd57293653e6b91f05065af6859f55ac394055af5b13b2e`.
- Предыдущая версия 3.19: [сборка 51942607709](https://github.com/Ceragon80/HardScan/actions/runs/51942607709), SHA-256 APK `3b5ae568491248bc64344ce3509f318ff36ed4ffac5a4fc4ac189f6471ea08c1`.
- Предыдущая версия 3.18: [сборка 51941580153](https://github.com/Ceragon80/HardScan/actions/runs/51941580153), SHA-256 APK `63c1fd444df1a294e65e5dbef3ba1805114e5f2460b3dba08b8715071330300d`.
- Предыдущая версия 3.17: [сборка 51940256960](https://github.com/Ceragon80/HardScan/actions/runs/51940256960), SHA-256 APK `088bdc39aa2e5f5f62d17587eb263d52294126d2b791a87889644db14d0abd81`.
- Предыдущая версия 3.16: [сборка 51936070737](https://github.com/Ceragon80/HardScan/actions/runs/51936070737), SHA-256 APK `30da98e223e5c8aa506930f00a1d0ca779e7ba86eb0813d172487dbf70830227`.
- Предыдущая версия 3.15: [сборка 51934647429](https://github.com/Ceragon80/HardScan/actions/runs/51934647429), SHA-256 APK `0ca61a04774d7f32b0cdc6662c5c65f676776e8c86bc84fb359273be308a6881`.
- Предыдущая версия 3.14: [сборка 51933153802](https://github.com/Ceragon80/HardScan/actions/runs/51933153802), SHA-256 APK `6dcf5c5e24d027ac53c5616fe1dd6d1cd73a0d10fd94c061c087ff2877a9eeb6`.
- Предыдущая версия 3.13: [сборка 51932128453](https://github.com/Ceragon80/HardScan/actions/runs/51932128453), SHA-256 APK `3051f667c37d271f05fc3315ab301b4120f4131da7527e9e2b957cfd029a1325`.
- Предыдущая версия 3.12: [сборка 51931122682](https://github.com/Ceragon80/HardScan/actions/runs/51931122682), SHA-256 APK `5ecd5fdd464e055415bb34b1d707bccfa8c93e937cba056ccde11392ede11cd4`.
- Предыдущая версия 3.11: [сборка 51928882088](https://github.com/Ceragon80/HardScan/actions/runs/51928882088), SHA-256 APK `293112b794198f3bfb634efd9228df133f5a22b3d03114a59c3881e1e437aeda`.
- Предыдущая версия 3.10: [сборка 51927239267](https://github.com/Ceragon80/HardScan/actions/runs/51927239267), SHA-256 APK `44d35cba8118302eca29575eee27ba8ec8f9b5e001f76688fac49573ab64cd4b`.
- Предыдущая версия 3.09: [сборка 51919825878](https://github.com/Ceragon80/HardScan/actions/runs/51919825878), SHA-256 APK `0e38ad9af3ff47712e28235d331a7e85fb26e6d76764c7539f4c803fd6281c5e`.
- Предыдущая версия 3.08: [сборка 51914170147](https://github.com/Ceragon80/HardScan/actions/runs/51914170147), SHA-256 APK `1156f33e7d1c9a01cf7c8deef100331c06f552d275d38c1b955a7b078c7e99ac`.
- Предыдущая версия 3.07: [сборка 51911451050](https://github.com/Ceragon80/HardScan/actions/runs/51911451050), SHA-256 APK `62be416133b53749566a8c6a9c9383404deacd243adffa35d5f536d9cb9043b7`.
- Предыдущая версия 3.06: [сборка 51906415355](https://github.com/Ceragon80/HardScan/actions/runs/51906415355), SHA-256 APK `74a01921196edbfdabce2246f861e4474b6fa21344810a3bcd90c8ffb8519bf2`.
- Предыдущая версия 3.05: [сборка 51850422354](https://github.com/Ceragon80/HardScan/actions/runs/51850422354), SHA-256 APK `bd29576d9802cd5cb55939a12de353ffc3b85beb43af4905861ff74019888ed2`.
- Предыдущая версия 3.04: [сборка 51848970354](https://github.com/Ceragon80/HardScan/actions/runs/51848970354), SHA-256 APK `4e58b0f48999712d88bc689da3d87d26defd1bdb44cd50eb610db66f038ec19c`.
- Предыдущая версия 3.03: [сборка 51848163564](https://github.com/Ceragon80/HardScan/actions/runs/51848163564), SHA-256 APK `9cddefdef57d550af4349b73998e49e518ded9c3189fc592f2e133df70964e2a`.
- Предыдущая версия 3.02: [сборка 51845920236](https://github.com/Ceragon80/HardScan/actions/runs/51845920236), SHA-256 APK `46451ddddc1abdf4015abe71cc33218f68fdb3c75d520f628b3dda824536b879`.
- Предыдущая версия 3.01: [сборка 51841685612](https://github.com/Ceragon80/HardScan/actions/runs/51841685612), SHA-256 APK `28b8a679c89fafcf6d787eb6251f7159953f1b0928c809ec37b04ee14ad0d364`.
- Предыдущая версия 3.00: [сборка 51840913887](https://github.com/Ceragon80/HardScan/actions/runs/51840913887), SHA-256 APK `321d048ae26e59ca3b8f8d04d206b10ecffea0592d4b0279bcc29a8bd1c938eb`.
- Предыдущая версия 2.99: [сборка 51839356407](https://github.com/Ceragon80/HardScan/actions/runs/51839356407), SHA-256 APK `1e8b555a801eaa889ebe275b7ddd9eff709ddbfa7fb241c9badddf437857bc36`.
- Предыдущая версия 2.98: [сборка 51838388780](https://github.com/Ceragon80/HardScan/actions/runs/51838388780), SHA-256 APK `fdfae04568184474bc4c40b2a77a5e4b87636eb7f0e8e2657955982c4a803828`.
- Предыдущая версия 2.97: [сборка 51837040641](https://github.com/Ceragon80/HardScan/actions/runs/51837040641), SHA-256 APK `d3c04f555cc9a0215fd54896db113098274f42cb00242fb68d201b2b06a97d32`.
- Предыдущая версия 2.96: [сборка 51835858927](https://github.com/Ceragon80/HardScan/actions/runs/51835858927), SHA-256 APK `f95dbd4000b8d2e45226462156a395c4345d636709f01f90538dae68c7613ff9`.
- Предыдущая версия 2.93: [сборка 51832686087](https://github.com/Ceragon80/HardScan/actions/runs/51832686087), SHA-256 APK `100a100f4f5a6a64acdda6cd871d558feab3a025e020825ac8ba3e4b6f754f60`.
- Предыдущая версия 2.92: [сборка 51825450835](https://github.com/Ceragon80/HardScan/actions/runs/51825450835), SHA-256 APK `9921d68a80c4fe020530a8c8ee729c3a72afa5a42bdf343460bd881bdde8c1c7`.
- Предыдущая версия 2.91: [сборка 51806744792](https://github.com/Ceragon80/HardScan/actions/runs/51806744792), SHA-256 APK `451cdb4aa2c330160dbadc7978c3836ec2a7e4e5d89b174c4ea7acaecd7b78af`.
- Предыдущая версия 2.90: [сборка 51802343227](https://github.com/Ceragon80/HardScan/actions/runs/51802343227), SHA-256 APK `a1784a74bdb6795234d53015b27b96ebeeabea6b3ab9f86ac521246bc4a1aed1`.
- Предыдущая версия 2.89: [сборка 51801796874](https://github.com/Ceragon80/HardScan/actions/runs/51801796874), SHA-256 APK `7adc1fbe2e5668f6086962d707880e461024e952543247054cb4726cbabc2f9a`.
- Предыдущая версия 2.88: [сборка 51789547470](https://github.com/Ceragon80/HardScan/actions/runs/51789547470), SHA-256 APK `48db06dd2867a4c431e6b7738026f0e53c2cff215dfdc0b90a1515d48506b89a`.
- Предыдущая версия 2.87: [сборка 51785211189](https://github.com/Ceragon80/HardScan/actions/runs/51785211189), SHA-256 APK `1261dba5be2b3f6259cdc29b01443ed229a840e7b2c610cbb7699aeeb61aa21c`.
- Предыдущая версия 2.86: [сборка 51783360477](https://github.com/Ceragon80/HardScan/actions/runs/51783360477), SHA-256 APK `f834ae5fa06d078b6e8a01da25c290d051b05a96ff712f0ad62a04a80debc75a`.
- Предыдущая версия 2.85: [сборка 51781020736](https://github.com/Ceragon80/HardScan/actions/runs/51781020736), SHA-256 APK `a20101cde7d2cc5e3daf3164a0ee1b633155797c8b403dd0825f45046eee1947`.
- Предыдущая версия 2.84: [сборка 51779641294](https://github.com/Ceragon80/HardScan/actions/runs/51779641294), SHA-256 APK `e0cd96f1b70bc52ddf2290f26b4f9670feacd72a8201f56923192c96435076fd`.
- Предыдущая версия 2.83: [сборка 51778325631](https://github.com/Ceragon80/HardScan/actions/runs/51778325631), SHA-256 APK `18d7edae3f745cac3394a579ffd7ad4c0de45139e58b4da4d68ea4125d836390`.
- Предыдущая версия 2.82: [сборка 51777019073](https://github.com/Ceragon80/HardScan/actions/runs/51777019073), SHA-256 APK `f67035dbc450541915f73e57f90555092b6dc243b86aed6899ade945bc72b6f7`.
- Предыдущая версия 2.81: [сборка 51775444214](https://github.com/Ceragon80/HardScan/actions/runs/51775444214), SHA-256 APK `a516d63cb60410a4b56039f96fa553349567ec1e02df9c6daa76fe10567544c1`.
- Предыдущая версия 2.80: [сборка 51774099928](https://github.com/Ceragon80/HardScan/actions/runs/51774099928), SHA-256 APK `2776746755e09ba31b460dda0ff001880feed8881b894ba440d8ec23e5be8c22`.
- Предыдущая версия 2.79: [сборка 51763012063](https://github.com/Ceragon80/HardScan/actions/runs/51763012063), SHA-256 APK `ef9b72df19ca4814307037fc05f5ba245bd871c7fd578f19a03abb9893f46e3b`.
- Предыдущая версия 2.78: [сборка 51753443252](https://github.com/Ceragon80/HardScan/actions/runs/51753443252), SHA-256 APK `d7dbe6aecc109890bc4cf852e3d9326bf471d59fc16f5c067a6114f2023f28c8`.
- Предыдущая версия 2.77: [сборка 51750189192](https://github.com/Ceragon80/HardScan/actions/runs/51750189192), SHA-256 APK `997ca641d329ce3490c1556cdfea6b26f8a9a032b75f4509c216e8a7acf2f7a3`.
- Предыдущая версия 2.76: [сборка 51740852884](https://github.com/Ceragon80/HardScan/actions/runs/51740852884), SHA-256 APK `1df20c44559b26428b0f6c537e4425b7ec8a961b1e0917780ddd7221e694c0ac`.
- Предыдущая версия 2.75: [сборка 51733359325](https://github.com/Ceragon80/HardScan/actions/runs/51733359325), SHA-256 APK `ee14a42d3cbeb60ddda1e03dc678db32a99e43ff776f5e7badac23d9c44ec773`.
- Предыдущая версия 2.74: [сборка 51730332347](https://github.com/Ceragon80/HardScan/actions/runs/51730332347), SHA-256 APK `b5d628599bca794bb3d8669ec6b5b7c499e0d64944e2058e483f8e9327ba3260`.
- Предыдущая версия 2.73: [сборка 51728239774](https://github.com/Ceragon80/HardScan/actions/runs/51728239774), SHA-256 APK `a8791659a21779ff9782ccc8a469845c45d0b876df024bfc4e347864fd6c7753`.
- Предыдущая версия 2.72: [сборка 51724229342](https://github.com/Ceragon80/HardScan/actions/runs/51724229342), SHA-256 APK `fc2dc972bce746df43d5a027652b3893243b133556da162cd86106ce380dbf00`.
- Предыдущая версия 2.71: [сборка 51666351712](https://github.com/Ceragon80/HardScan/actions/runs/51666351712), SHA-256 APK `79552101718cddba45a2299aacda242d7756a7afb69ecce2f08d52fbdc1ec941`.
- Предыдущая версия 2.70: [сборка 51665042572](https://github.com/Ceragon80/HardScan/actions/runs/51665042572), SHA-256 APK `6a90cee6ec40b48bbb06fad8a3dd5c1943c0e1de210efc6fbbc71cf7f403da65`.
- Предыдущая версия 2.69: [сборка 51663327405](https://github.com/Ceragon80/HardScan/actions/runs/51663327405), SHA-256 APK `5c00b5d222d452e20e996ba85eece93ea43af0890069ab3bc2d4ce611e0b8309`.
- Предыдущая версия 2.68: [сборка 51660950810](https://github.com/Ceragon80/HardScan/actions/runs/51660950810), SHA-256 APK `6df9a36b1cb4b332a342abd000b102de1ca7f6e4e8691f339f8e014803215594`.
- Предыдущая версия 2.67: [сборка 51656470381](https://github.com/Ceragon80/HardScan/actions/runs/51656470381), SHA-256 APK `c3157992710b45fa61370d641cdb9d33aabc056fbc2c1bf363536fb232dc8dc2`.
- Предыдущая версия 2.66: [сборка 51654745510](https://github.com/Ceragon80/HardScan/actions/runs/51654745510), SHA-256 APK `0da84ec46e293a6742cfea5132377548ebe5ffde29dea206bff0fe7cdc1ef981`.
- Предыдущая версия 2.65: [сборка 51652726458](https://github.com/Ceragon80/HardScan/actions/runs/51652726458), SHA-256 APK `beec66ad327dde39e3b4e02e5b81a611f7ab8e338182f1bd51cc03008424d2b7`.
- Предыдущая версия 2.64: [сборка 51650884556](https://github.com/Ceragon80/HardScan/actions/runs/51650884556), SHA-256 APK `530030a1e59353686d7c50e59f1f7f19e5af16b7d63ee8173912deb99f9d46c1`.
- Предыдущая версия 2.63: [сборка 51621921088](https://github.com/Ceragon80/HardScan/actions/runs/51621921088), SHA-256 APK `74ab9e12b2e33df2bc735b1973869f4a3e2d96c0f98c5b072e41143faadb3579`.
- Предыдущая версия 2.62: [сборка 51621385426](https://github.com/Ceragon80/HardScan/actions/runs/51621385426), SHA-256 APK `1d6114de522c4469931a0fea7851fa289baf4fdb607f891b77701d0113cfb411`.
- Предыдущая версия 2.61: [сборка 51616173897](https://github.com/Ceragon80/HardScan/actions/runs/51616173897), SHA-256 APK `e720bfeb89ac7758d1236439cb14e62d640766541076d7cd338ab28cf64ec543`.
- Предыдущая версия 2.60: [сборка 51611371217](https://github.com/Ceragon80/HardScan/actions/runs/51611371217), SHA-256 APK `6027454a243727af422398538330c7bec103282cc38878f6b6373cab7152d596`.
- Предыдущая версия 2.59: [сборка 51610808472](https://github.com/Ceragon80/HardScan/actions/runs/51610808472), SHA-256 APK `1b2983ddfad30b6f1205aa3bf1a0260fea918e9c9dcc56e91b02a861672114ec`.
- Предыдущая версия 2.58: [сборка 51609098926](https://github.com/Ceragon80/HardScan/actions/runs/51609098926), SHA-256 APK `2d579aca89fa9695f9a8f7f4b2f5ccf74f64e13d1199c801e13c36ca9186eded`.
- Предыдущая версия 2.57: [сборка 51604140179](https://github.com/Ceragon80/HardScan/actions/runs/51604140179), SHA-256 APK `885011aa7822fc1b8ebe83f33e9369e6df66e203a67e572b37c930898f8abe49`.
- Предыдущая версия 2.56: [сборка 51601262601](https://github.com/Ceragon80/HardScan/actions/runs/51601262601), SHA-256 APK `e3c36bc2b399b880a093c45748d3177b5ed89bbaaa006e709afb942edf7dad38`.
- Предыдущая версия 2.55: [сборка 51598966478](https://github.com/Ceragon80/HardScan/actions/runs/51598966478), SHA-256 APK `0d064142ad3307ada6cc2e3e614f33990486eb0e85185b8a1e9a6c259bb5c269`.
- Предыдущая версия 2.54: [сборка 51597334979](https://github.com/Ceragon80/HardScan/actions/runs/51597334979), SHA-256 APK `3d0f985e769999f79a998ca3684eb870e6b88d8a414842437414664dc01e5cda`.
- Предыдущая версия 2.53: [сборка 51591407738](https://github.com/Ceragon80/HardScan/actions/runs/51591407738), SHA-256 APK `24067384f73360576abea627b824ec013bd134f23e7aeb650e46c2c070595055`.
- Предыдущая версия 2.52: [сборка 51586420864](https://github.com/Ceragon80/HardScan/actions/runs/51586420864), SHA-256 APK `b9692fe13c236d8391b31d16603a47850d6bd62f6bbaf081799138c8d9eea4a6`.
- Предыдущая версия 2.51: [сборка 51574867951](https://github.com/Ceragon80/HardScan/actions/runs/51574867951), SHA-256 APK `9f443c20bc060ae0de03688b383d7fe858bbf92151838144321d59fd515ed6c5`.
- Предыдущая версия 2.50: [сборка 51572429115](https://github.com/Ceragon80/HardScan/actions/runs/51572429115), SHA-256 APK `a849bc59b656658b8bb38fa4a2d95e19775adbeb1e6c7e140fca86fc8a168fa2`.
- Предыдущая версия 2.49: [сборка 51565997404](https://github.com/Ceragon80/HardScan/actions/runs/51565997404), SHA-256 APK `eabcbf2a232079f2d771f5c5722a62dc2024a8c06e951a66b2e2bf13fe56ba57`.
- Предыдущая версия 2.48: [сборка 51442270408](https://github.com/Ceragon80/HardScan/actions/runs/51442270408), SHA-256 APK `debd0096c1479cf2ff67d0b29d04b711ea8c6327d7bbf4cbdc6b5d6b12cce9e4`.
- Предыдущая версия 2.47: [сборка 51440365265](https://github.com/Ceragon80/HardScan/actions/runs/51440365265), SHA-256 APK `9b7a70e7c299b33bee179760a4839f2b4737f6a03f09f2c57293e1498249b1f7`.
- Предыдущая версия 2.46: [сборка 51436628619](https://github.com/Ceragon80/HardScan/actions/runs/51436628619), SHA-256 APK `b4c57e46fa5a26a13787e923a367cf555b1e2b5979d83dcf7647a3abb0422bc5`.
- Предыдущая версия 2.45: [сборка 51429937329](https://github.com/Ceragon80/HardScan/actions/runs/51429937329), SHA-256 APK `98e0dbafd30ea52147783b1a21725084a140d91065c32300c34993dc070261e2`.
- Предыдущая версия 2.44: [сборка 51429194387](https://github.com/Ceragon80/HardScan/actions/runs/51429194387), SHA-256 APK `c7ee7c2b461d925bfc2071dfc419580f1c4172cbd72f5cafa6e1dee5a9ba4404`.
- Предыдущая версия 2.43: [сборка 51417656038](https://github.com/Ceragon80/HardScan/actions/runs/51417656038), SHA-256 APK `10d3d1ea9fe6e378c692a3709ecdb2438283fbb9dfa5ce95eb56890eed9484b3`.
- Предыдущая версия 2.42: [сборка 51410338916](https://github.com/Ceragon80/HardScan/actions/runs/51410338916), SHA-256 APK `63ef6ed502a8f2d32d80de69b592494a70e422dc37d6da023d2ed0710ead9cd1`.
- Предыдущая версия 2.41: [сборка 51349581258](https://github.com/Ceragon80/HardScan/actions/runs/51349581258), SHA-256 APK `74bf26509646c1ce5fca685265350b72e2c151f7d8a85e499ee24e277f535d4d`.
- Предыдущая версия 2.40: [сборка 51343465211](https://github.com/Ceragon80/HardScan/actions/runs/51343465211), SHA-256 APK `436573b6a5800609acdae6412bf1e757122421a13749efdd46da58590e41bf68`.
- Предыдущая версия 2.39: [сборка 51335015143](https://github.com/Ceragon80/HardScan/actions/runs/51335015143), SHA-256 APK `6f62174c9b2f47fc70b45b72fd5c9609865daff4abdc6b296bec7e59fee3fa86`.
- Предыдущая версия 2.38: [сборка 51331693947](https://github.com/Ceragon80/HardScan/actions/runs/51331693947), SHA-256 APK `faed5b2e0336f08bc73fd32378b5bcccc6584ff1bb4becc3fd28721c800a21b3`.
- Предыдущая версия 2.37: [сборка 51328777634](https://github.com/Ceragon80/HardScan/actions/runs/51328777634), SHA-256 APK `c4fad05abf4a72c03e4326ac8388c81c212cb2ae6edfd49537faa7b191e800ed`.
- Предыдущая версия 2.36: [сборка 51325202543](https://github.com/Ceragon80/HardScan/actions/runs/51325202543), SHA-256 APK `73f91474ea4214f714d551e3cf40993899346bcd6e9ae1b7471ff244775ed1e2`.
- Предыдущая версия 2.35: [сборка 51323329055](https://github.com/Ceragon80/HardScan/actions/runs/51323329055), SHA-256 APK `ded6bc3bbc74dd1dec5b6a9a06c1575bff7496a0081c98e7716809d9be0c9614`.
- Предыдущая версия 2.34: [сборка 51322053770](https://github.com/Ceragon80/HardScan/actions/runs/51322053770), SHA-256 APK `c1bda6134b96366ab93c3afad0b163f582f7c0fcd50b42081d2f94f226b924c2`.
- Предыдущая версия 2.33: [сборка 51317983680](https://github.com/Ceragon80/HardScan/actions/runs/51317983680), SHA-256 APK `8bdfd36c85e58ed17da5c9070a2d38d98a9947d7e8adf97c5c5ff77364d4cd60`.
- Предыдущая версия 2.32: [сборка 51300279134](https://github.com/Ceragon80/HardScan/actions/runs/51300279134), SHA-256 APK `7b246260fad4a1f64b8becf2318295be0884874bd7116e8ac2ad4af33ab62d00`.
- Предыдущая версия 2.31: [сборка 51296059101](https://github.com/Ceragon80/HardScan/actions/runs/51296059101), SHA-256 APK `78f35a69c477d8ddd40e0e3a72daae031320b18ff2b7f3dcb1c7256424c51059`.
- Предыдущая версия 2.30: [сборка 51295268732](https://github.com/Ceragon80/HardScan/actions/runs/51295268732), SHA-256 APK `ded1f51b6a53b9090d0a1302277d68c61fe919bed029c5a9310b4bab032602e5`.
- Предыдущая версия 2.29: [сборка 51290741276](https://github.com/Ceragon80/HardScan/actions/runs/51290741276), SHA-256 APK `936ae8d2da881e1c964ba20cb068f5cf7ccc9c23f1dbce20546fa0bc03a50411`.
- Предыдущая версия 2.28: [сборка 51289787377](https://github.com/Ceragon80/HardScan/actions/runs/51289787377), SHA-256 APK `9b838f97ea74caaf77695a09f4d49f203a7ed7dd2304fa393bafd8eda53171dc`.
- Предыдущая версия 2.27 (**вылетает на MIMO, не ставить**): [сборка 51287209556](https://github.com/Ceragon80/HardScan/actions/runs/51287209556), SHA-256 APK `241d16571b00cf70161f4e26042bbbafb4f84ced82f995b466d2a64d81da9f7a`.
- Предыдущая версия 2.26: [сборка 51286619333](https://github.com/Ceragon80/HardScan/actions/runs/51286619333), SHA-256 APK `c0ae24f439b34399ebdd4576083dcba1cd1a9b2cbcac1926e55f1537002a0a6d`.
- Предыдущая версия 2.25: [сборка 51285718639](https://github.com/Ceragon80/HardScan/actions/runs/51285718639), SHA-256 APK `ccfc43cd3bed7b04b7fd4f782bcf7d0504c46b6d5ca6476805d4a64f381cef54`.
- Предыдущая версия 2.24: [сборка 51262678791](https://github.com/Ceragon80/HardScan/actions/runs/51262678791), SHA-256 APK `4c1f6ec50e8849e1d2076b6191345e6784361cf088984e9b42756891072809af`.
- Предыдущая версия 2.23: [сборка 51260604918](https://github.com/Ceragon80/HardScan/actions/runs/51260604918), SHA-256 APK `02158aeadf0c7f75e8ee998fadb57de9ba7d306fa35f7ac3a13675d6f37b9819`.
- Предыдущая версия 2.22: [сборка 51257005201](https://github.com/Ceragon80/HardScan/actions/runs/51257005201), SHA-256 APK `f177d48b27d4b2e9cf4f329836f1326e0b275872f1c8263dcc6b9030c6d61f2a`.
- Предыдущая версия 2.21: [сборка 51253407124](https://github.com/Ceragon80/HardScan/actions/runs/51253407124), SHA-256 APK `89f719cd86d2eedb44aecb6e1ae64aba258bf0fe867e27a49a593f610c10f8bc`.
- Предыдущая версия 2.20: [сборка 51175572171](https://github.com/Ceragon80/HardScan/actions/runs/51175572171), SHA-256 APK `511c927ed8256702800bff168d99e296669d193edd9ad0f8afc924b52328d6b4`.
- Предыдущая версия 2.19: [сборка 51172476346](https://github.com/Ceragon80/HardScan/actions/runs/51172476346), SHA-256 APK `ad56eb32e9ee5fc13c1bd8044fedd05f67566648123d56daf08da23c63eab496`.
- Предыдущая версия 2.18: [сборка 51166355763](https://github.com/Ceragon80/HardScan/actions/runs/51166355763), SHA-256 APK `fd756aa7a3de9b143668d1da1296ad46cb7e9d7c20e92e09683e142b7fe64ffa`.
- Предыдущая версия 2.17: [сборка 51157557877](https://github.com/Ceragon80/HardScan/actions/runs/51157557877), SHA-256 APK `c9d321fd65336ba0524bfd438c26429f463bc7d6833dfe57fd64a6042c506b77`.
- Предыдущая версия 2.16: [сборка 51155940728](https://github.com/Ceragon80/HardScan/actions/runs/51155940728), SHA-256 APK `2ff262914766939296d2d7f7033a7ec43078b9d758ab052c1396f3b3e848a4bb`.
- Предыдущая версия 2.15: [сборка 51153647395](https://github.com/Ceragon80/HardScan/actions/runs/51153647395), SHA-256 APK `80019cc5ba80b5c6886a0f7ae5c8411168c8c2df119df02fc06765fbe8c748b4`.
- Предыдущая версия 2.14: [сборка 51148584495](https://github.com/Ceragon80/HardScan/actions/runs/51148584495), SHA-256 APK `401d338e07f848fac5baf7629b296bc7c565353c5ea3308fd8f1fa337419f4b6`.
- Предыдущая версия 2.13: [сборка 51143852885](https://github.com/Ceragon80/HardScan/actions/runs/51143852885), SHA-256 APK `d95361ad24a32034ede5b39e7d5b0a09083f2cc9e4aba6bf7ed56d13b2152444`.
- Предыдущая версия 2.12: [сборка 51141483513](https://github.com/Ceragon80/HardScan/actions/runs/51141483513), SHA-256 APK `9c0305eddbcdf9aec16838d4fa2e220571f894acc842d891badea36f87c92263`.
- Предыдущая версия 2.11: [сборка 51139085965](https://github.com/Ceragon80/HardScan/actions/runs/51139085965), SHA-256 APK `d1911cbb803e390746504cc044c1da1b21bc0ea5ef45dc2908d3bb08763b69f3`.
- Предыдущая версия 2.10: [код](https://github.com/Ceragon80/HardScan/commit/5d90303598e770c7281e008be4dd0f80f69db8b0), [сборка 51133302109](https://github.com/Ceragon80/HardScan/actions/runs/51133302109), SHA-256 APK `b37190d76d052669ebc0e3c0db8afd9b0a2a36ff2be28d029814991435ee3771`.
- Рабочая цель: профессиональная инженерная диагностика **собственного** устройства (GSM, WCDMA, LTE; NR/5G — с 2.42, основа готова, нужна запись в сети 5G), качество уровня NSG / Cellular-Pro. Тестовая платформа POCO X6 Pro, MediaTek MT6897, Android 16, KernelSU, базовая прошивка P34. Проверки другой версии модема необходимы отдельно. Приоритет — устойчивый LTE и корректность декодера.

## 2. Источники и путь данных

- Основной словарь: [docs/icd.json.gz](docs/icd.json.gz), 323 определения ICD (LTE V3.4 и другие разделы). [Коды и формулы](docs/ICD_codes.md), [покрытие P34](docs/p34-coverage.md), [пассивные источники](docs/mtk-passive-sources.md), [RACH](docs/lte-199-rach.md), [RB, PMI и RSRQ](docs/lte-198.md), [2.10](docs/lte-210.md). Таблица [Radio_Lab_decoding_status.xlsx](docs/Radio_Lab_decoding_status.xlsx) — исторический справочник; сверять её с актуальным кодом и этим файлом.
- В точной прошивке P34 дополнительно исследовался `md1_mdmlayout` из соответствующей OTA. Это отдельный источник структур EM; не путать с EDB/MDDB для ICD. Оригинал частной базы/прошивки, логи и ключи не публиковать; получать и проверять локально только разрешённые материалы конкретной сборки.
- Поток DMF: 0x00 (ICD/L1 и внутренние сообщения), 0x96 (DSP), отдельное семейство EM 0x13; фиксировать целые кадры, версии, длину, SIM/CC/CW и временные метки.
- `DmfTrace` → `L1CellScan` → `IcdScan`, `LteL1Stream`, `OtaScan`/`LteMeas`, `MipcScan`, `GsmRrScan`/`GsmIdleScan`; `RadioState` → `RadioGraph` и `ExpertLte` → `ScreenAudit`/журнал. `RawTee`, `GateWriter`, `LiveSession`, `LteReport`, `CaptureService` обслуживают запись/экспорт; `CloudPanel`, `CloudJob` и очередь отвечают за отправку. Карта кода — раздел 4 HANDOFF.
- Различать три слоя: входной кадр, декодированное событие, отображение/экспорт. Общий поток может идти непрерывно, даже если конкретный вид отчёта отсутствует или поле потеряно при экспорте. Не утверждать, что поток прерван, пока не проверены кадры и время.
- В UI-журнале `mtk.live.ui_state` сохраняется фактическое состояние отрисованных параметров, источник, давность, SIM, вкладка, признаки пропуска. Не требует скриншотов; проверять по нему разницу RAW → live → экран → очищенный LTE-отчёт. Не публиковать персональные идентификаторы, переписку, координаты, временные идентификаторы, содержимое сигнализации или частные записи.

## 3. Подтверждённые поля и границы доказательств

| Группа | Подтверждённый источник / состояние | Что не подменять |
|---|---|---|
| Сота LTE и сигнал | ICD 0x415f: EARFCN/PCI, измерения по CC, RSRP/RSRQ/SINR, Rx0–3, TM/RI/CQI в валидных отчётах. 0x5c401: идентичность ECI/TAC, сеть и полоса; eNB производный от ECI с соответствующим форматом. | EARFCN/PCI не уникальный глобальный CellID. Ширина не вычисляется из одного диапазона. |
| PLMN/регистрация | SIB1, MIPC 0x408 и Android (отдельный резерв) при строгой сверке контекста. | Сеть регистрации, домашняя PLMN и список вещаемых PLMN — разные поля. |
| Две SIM | Привязка к SIM из проверенных отчётов, а при EM — только однозначная текущая сота и свежие измерения обеих SIM. При неоднозначности показывать отдельно, без назначения. | SIM по модулю/частоте наугад; перенос после смены соты. |
| TA LTE | Android TA, RAR TA (0x7581 v1, при реальном отчёте), отдельный EM MAC. На P34 подтверждён абсолютный TA из `EM_EL2_OV_STATUS_IND` (16715), структура 3764, payload 3712, module 101 не номер SIM; `is_ta_running` u8@3272, `ta_value` s32@3276 (0..1282), TA command@3284, EARFCN@3292, PCI@3296. Интервал в проверенных записях обычно около 500 мс. | Не путать абсолютное TA, относительную команду, прошлый RAR и Android. Ноль валиден. |
| UL PUSCH/PUCCH | DSP 0x16cd, отдельно по каналам и SIM, в дБм; 8 байт аргументов, i8 мощности @1/@2, i16 LE SIM @6 для проверенной P34 структуры. | Мощность не назначать конкретной CC без доказательства; PHR не заменяет Tx. |
| UL BSR и grant | ICD 0x7593 (короткий/длинный отчёт, LCG и индексы), MAC UL 0x7085 v2: гранты, выданные/использованные/ожидающие байты. | BSR-индексы — не байты; выдаваемые байты не PRB. |
| DL PDSCH | 0x5c01d/0x5c021: индекс CC, CW0/CW1, bps и BLER при TB>0. При CA нужна валидная конфигурация/идентификация. В 2.09 добавлена консервативная привязка BLER PCell CC0 в том же SIM/контексте. | При TB=0 нет нового BLER; измеренный 0% при TB>0 показывать. Не привязывать throughput PCell автоматически по правилу BLER. |
| CA | Конфигурированные и фактически принимающие SCell отдельно; счётчик доступных/настроенных несущих не означает активный приём. Выводить доп. несущие при подтверждённой активности, иначе не разворачивать пустые строки матрицы. | Не считать любое измерение SCell активной агрегацией. Не приписывать неизвестную частоту. |
| DL MCS/модуляция | DSP 0x1c0e RX_INFO: максимум MCS в отчёте по SIM и CC. В 2.10 неизвестная/неполная/зависящая от CSI subset таблица MCS → n/a модуляции, MCS сохраняется. | MCS 20 зависит от таблицы; RI не фактический rank, max MCS не распределение QAM по переданным TB. |
| RB/PMI | P34 `EM_EL1_STATUS_IND` 16735: RB DL/UL и PMI0 в проверенных валидных отчётах. PMI1 часто sentinel 255, не значение. Dedicated Mode отображает подтверждённые RB. | Не считать ширину канала занятыми RB; реальные доли rank/modulation не доказаны. |
| Частоты UL/DL | 2.10: TDD UL=DL по диапазону, FDD — подтверждённая парная частота; подпись «модем» только для валидного прямого UL; иначе «расчёт». | Не применять +18000 к TDD; расчёт не подтверждает передачу. |
| RRC/RACH | Состояние, события, SIB2 (Max Preambles, Preamble Step, Resolution Timer, RAR window), история R9 rach-Report из UEInformationResponse, отдельно R11 connEstFailReport и непосредственные MAC/RAR при действительном отчёте. | История UE не текущая попытка; интервал RRC CONNECTING→CONNECTED не Access Delay. |
| Скорость/BLER/RLC | Раздельные уровни PHY, SIM, Android; PDSCH по CW, RLC UL (0x5c229) и счётчики с периодом. | RLC retx не PHY/HARQ ReTx Rate. |
| GSM/VoLTE/WCDMA | GSM: idle, BCCH/SI, соседи, BSIC/RXLEV/RXQUAL, C/I, TA/реквизиты и переходы/события при наличии подтверждения; CSFB/VoLTE и профили RRC/EPS частично. Состояние подробно в исторических разделах README/HANDOFF. WCDMA существенно неполно. | Не переносить LTE-форматы на 2G/3G; не объявлять всё декодированным. |

## 4. Что изменилось с 1.97 до 3.52

- 1.97–2.00: 12 экспертных LTE-панелей, RACH/SIB2, раздельные источники, журналирование. История RACH и параметры конфигурации доступны, прямые задержка и начальная мощность не доказаны.
- 2.01: исправлена потеря записей/полей в очищенном LTE-отчёте (UL, BLER/iBLER, CQI arrays, EARFCN, радиометрики и счётчики). Проверять все три выхода, а не только экран.
- 2.02–2.04: CA Matrix/Data Metrics, DL/UL, PUSCH/PUCCH и CW BLER, раздельные конфигурированные/активные несущие. Не выводить фиктивные SCell.
- 2.05–2.07: действительный BLER 0% не превращается в n/a, измеренные RB, подписанный источник ширины, разведение «конфигурация неизвестна» и «активных SCell действительно 0»; история RACH внесена в аудит экрана.
- 2.08: режим «Диагностика DSP · 20 с» для целых DSP-блоков, когда штатная RAW-квота ограничивает их хвост. Старые архивы нельзя восстановить задним числом. В проверенном диагностическом окне DSP сохранился без обрезания; обычная запись может достигать лимита. Статус raw_dsp_status отделяет ограничение архива от потери live-потока.
- 2.09: независимая сверка шести записей: 292 CC0 BLER отчёта рядом с измерениями той же SIM, максимум семь тиков; новый путь допускает только предшествующий валидный CC0 с разницей (0,8] тиков, версия 3 и TB>0; очищается при смене контекста, освобождении, HO, откате времени, не работает для SCell. Скорость и счётчик CA не изменены.
- 2.10: TDD UL и неизвестная таблица MCS (см. выше). Проверки FDD/TDD/SDL, SIM, возраст и откат часов, неполная RRC config, altCQI all/subset/reserved, invalid MCS. На существующем B38 журнале прямой UL не подтверждён, поэтому для прямого поля добавлен синтетический тест.
- 2.11: ограниченная история R9 и R11 по SIM на странице RACH, отдельный экспорт R11, исправлен предел 64 преамбулы в журнале экрана (стандарт — 200). [Подробности](docs/lte-211-rach-history.md).
- 2.12: SIB1 больше не стирает сохранённые SIB2/SIB3 соты; параметры RACH из SIB2 хранятся по соте и показываются с ↺ и датой. [Подробности](docs/lte-212-sib2-cache.md).
- 2.13: причины RLF и неудачных хэндоверов, время восстановления после любого обрыва, исправлены перепутанные цели RRC «данные»/«сигнализация». [Подробности](docs/lte-213-link-failures.md).
- 2.14: причина, номер попытки и результат RACH из текста DMF; настройки RACH новой соты из команды хэндовера; ширина полосы UL. Коммит `dd5dca6` содержит упавший CaCardTest, исправлен в `e516ab0`; его сборку не ставить. [Подробности](docs/nsg-gap-sources.md).
- 2.15: MCS, модуляция и доля повторов UL, модуляция последнего блока DL, антенны базовой станции из EM 16735. На телефоне поля были пусты: вторая SIM не была в LTE, исправлено в 2.16. [Подробности](docs/lte-215-em-phy.md).
- 2.16: кадры EM привязываются по модулю SIM внутри кадра. RACH из 2.14 подтверждён на телефоне двумя отчётами R9. [Подробности](docs/lte-216-em-sim.md).
- 2.17: Rank 1–4 Usage и график за 60 с как доли отчётов RI. Повтор двух журналов телефона: учтены все 290 приростов, все у верной SIM. [Подробности](docs/lte-217-rank.md).
- 2.18: полевой журнал 2.17 (1797972072208) подтвердил поля 2.15, привязку 2.16 и доли Rank на телефоне. Исправлены доли Rank при записи, начатой внутри соединения; MCS 29–31 помечен «повтор». [Подробности](docs/lte-218-field-check.md).
- 2.19: агрегация. Кадры EM 16735 с несколькими несущими больше не отбрасываются; частота `cellIndex` доказана (132 из 132 скоростей DL и 82 из 82 UL совпали со вторым источником). CA Matrix, Data Metrics, MIMO, Cell Table свёрстаны по видео NSG. На телефоне ещё не проверено. [Подробности, раскладка и что осталось](docs/lte-219-aggregation.md).
- 2.20: строки D/U второй несущей есть только при агрегации; отчёт с двумя несущими сразу после `lte_ca_config` больше не теряется (68 кадров из 75 вместо 54). На телефоне агрегация в 2.19/2.20 ещё не подтверждена. [Подробности](docs/lte-220-short-aggregation.md).
- 2.21: журналы 2.20 подтвердили агрегацию на телефоне и показали потерю кадров EM, где у SCell нет UL, — исправлено. Подробности сообщений сигнализации по нажатию, доли модуляций DL/UL из записей DSP, колонка SCell только при агрегации. На телефоне ещё не проверена. [Подробности и что искать дальше](docs/lte-221-signaling-modulation.md).
- 2.22: AMBR и состояние каналов из NAS, диапазоны телефона из UE Capability (совпали с NSG), сохранение по SIM с датой, четыре антенны в MIMO; заглушки −140/−145 дБм больше не выдаются за измерение. На телефоне ещё не проверена. [Подробности и что искать дальше](docs/lte-222-ambr-bands-antennas.md).
- 2.23: TAC, ECellID и PLMN сразу после старта (регистрация MIPC, сверенная со списком несущих); GUTI, TMSI, IMSI, APN, IP, P-CSCF на экране, в журнал не пишутся. IMSI, IP и P-CSCF модем в трассе затирает нулями, они берутся у Android; на телефоне ещё не проверено. [Подробности и что проверить](docs/lte-223-identity.md).
- 2.24: мощность PUSCH, PUCCH, SRS по несущим, PHR и мощность преамбулы RACH из кадра EM 16735; сверено с DSP, PHR ICD и RRC. На телефоне ещё не проверено. [Подробности и что осталось](docs/lte-224-tx-power.md).
- 2.25: Access Delay, этапы, тип доступа, C-RNTI (только экран) и SIM попытки из кадра EM 16715; доли Rank из DSP, если нет счётчиков. На телефоне ещё не проверено. [Подробности](docs/lte-225-access-delay.md).
- 2.26: управление в панели снизу, сверху одна строка; графики на всю высоту. Сама панель на телефоне ещё не проверена: здесь нет Android, проверены сборка и отрисовка графиков.
- 2.27: сверху нет ни одного элемента управления (просьба владельца, не возвращать); ☰, точки и SIM в одном нижнем ряду. На телефоне ещё не проверено.
- 2.28: исправлен вылет MIMO при несущей без номера (ошибка с телефона воспроизведена тестом); ошибка страницы больше не закрывает приложение. На телефоне ещё не проверено.
- 3.52: Порядок страниц перетаскиванием, Cell Table второй, RSRQ над Carrier RSSI
- 3.51: Link Check: почему нет агрегации и почему телефон не уходит на более сильную соту
- 3.50: один переключатель «Все данные (как NSG)» в меню
- 3.49: пустой экран 3G: уровень и сота от Android, запрос скрытых данных выключен
- 3.48: расстояние по TA на карте из ежесекундного кадра, последнее остаётся с возрастом
- 3.47: опытный режим для любого процессора MediaTek и отчёт о потоке
- 3.46: знаки сетей в легенде карты
- 3.45: легенда карты для 3G
- 3.44: скорость и уровни каждой несущей на графиках
- 3.43: показатели не пропадают, состояние и вклад несущих
- 3.42: Прочерк вместо скорости SIM у пропавших несущих; пустые строки соседей без «нет в базе»
- 3.41: Новое меню настроек: разделы, иконки, пояснения, переключатели
- 3.40: Строки стоят на местах; вид «Только полученные»; переключатель в ☰ → Экран
- 3.39: номер площадки на месте, адрес бежит
- 3.38: объёмная графика, подсказка с текущим значением
- 3.37: под соседями адрес бегущей строкой
- 3.36: адреса соседних сот, карточка сектора
- 3.35: Если модем занят другой программой, Радиолаб освобождает его и подключается
- 3.34: Сбор данных при закрытом экране; повторы и причина, когда модем не подключился
- 3.33: поля сообщений 2G и поправка мощности от базовой
- 3.32: долгая загрузка по времени или объёму
- 3.31: скорость через серверы Яндекса
- 3.30: запись одной кнопкой, скорость под VPN
- 3.29: измерение скорости
- 3.28: аудит 4G, возможности телефона, CQI по полосе
- 3.27: сверка 5G по двум источникам, передающая антенна
- 3.26: нехватка мощности на карте и в отчёте, проверка верности экранов
- 3.25: хватает ли телефону мощности UL (4G и 5G), SAR, верные единицы MPR
- 3.24: почему нет 5G — на карте, в отчёте по заезду и в треке; «сеть не дала» не раньше 3 секунд
- 3.23: Почему нет 5G
- 3.22: Строки не обрезаются, новые события 4G
- 3.21: Линии графика включаются по легенде
- 3.20: Линия на графике: справа сейчас, слева вся запись
- 3.19: Понятные графики и история слева
- 3.18: Сбои доступа и состояние регистрации 4G
- 3.17: Экран «За рулём», события на графиках, шторка
- 3.16: Потери вверх и ошибки CRC в 4G
- 3.15: Настоящая 5G и только значок
- 3.14: 5G NSA на карте
- 3.13: C/I и мощность 2G при передаче данных
- 3.12: плохой 2G, MIB соты 5G, потерянные кадры EM
- 3.11: причины отказов по стандартам, объяснение сбоев
- 3.10: качество 2G в ожидании, нажатие на линию
- 3.09: анализ сигнализации 2G, секторы под пальцем
- 3.08: 2G: доступ без ответа, две соты на одном ARFCN
- 3.07: настройки соты из SIB
- 3.06: перебор SCell, DNS, диапазоны телефона
- 3.05: TTI bundling и антенна передачи
- 3.04: редкие данные по запросу к модему
- 3.03: AMBR после переподключения
- 3.02: AMBR и QCI по запросу к модему
- 3.01: реестр Android: запреты, оценка канала, QoS, качество звонка
- 3.00: соты 4G в списке после ухода в 3G
- 2.99: блокировка соты без потери сети
- 2.98: опрос модема: несущие, антенны, QoS, расшифровка
- 2.97: опрос модема командами чтения
- 2.96: блокировки: выбор соты из списка, полное снятие, переход в нужную сеть
- 2.93: блокировки модема с перезапуском радио, несколько частот
- 2.92: вторая несущая и 5G в отчёте, счётчики HSPA
- 2.91: что мешает связи во всех сетях, таблица диапазонов
- 2.90: карта по направлению движения
- 2.89: ровные графики и потеря сети
- 2.88: доставка, передатчик и настройки 5G
- 2.87: меньше экранов, «О приложении», иконка
- 2.86: ход звонка VoLTE
- 2.85: звонок с уходом в 2G
- 2.84: приём по антеннам
- 2.83: антенны и температура
- 2.82: 5G под нагрузкой
- 2.81: детали линии 5G
- 2.80: 5G NSA и проверка 5G
- 2.79: блокировки модема
- 2.78: запрос скрытых данных у модема (опыт)
- 2.77: Frame Timing, SINR соседей, iBLER
- 2.76: сравнение SIM на карте, отчёт PDF и архив
- 2.75: правила сети и соседи в 3G
- 2.74: приложение не замораживается во время записи, режим H+ и 3G
- 2.73: запись без ограничения времени, восстановление связи с модемом
- 2.72: исправлены звонки и данные 2G и 3G, кодек речи, EDGE у SIM2
- 2.71: потоки DSP сохраняются по всей записи
- 2.70: перехват радио второй SIM, исключённые соты, период TAU
- 2.69: Cell ID и сдвиг кадра соседей 2G, DTX, статистика RACH
- 2.68: сети, VoLTE и пейджинг по данным модема, успешность процедур без 0x7626
- 2.67: подсказки по долгому нажатию, таймеры RRC, соседи 2G и 3G из LTE
- 2.66: отчёт по заезду с таблицей по сотам
- 2.65: разбор обрывов и сбои на карте
- 2.64: страница Signaling Analysis и полный разбор NAS
- 2.63: в меню карты можно скрыть номера площадок и секторы, точки остаются
- 2.62: столбец «Статус соты» в таблице сот
- 2.61: 3G из потока модема (EM и RRC UMTS), страницы WCDMA как в NSG, листание только страниц текущей сети
- 2.60: демонтированные сектора не импортируются, выключенные остаются и ищутся как обычные; на настоящей таблице ещё не проверено
- 2.59: демонтированные сектора не импортируются, выключенные помечены; исправлено чтение сохранённой базы с «;» в адресе; на настоящей таблице ещё не проверено
- 2.58: расстояние до станции по GPS и TA рядом; DRX, таймеры MAC, события измерений, символы PDCCH, RLC UL и гранты UL из родных ICD; на телефоне ещё не проверено
- 2.57: строка станции с полным адресом; точки внизу переключают страницы нажатием и пальцем; на телефоне ещё не проверено
- 2.56: импорт таблицы сот оператора с шапкой владельца; настоящий файл ещё не проверен
- 2.55: импорт сот 2G/3G/4G с адресом, внизу каждой страницы строка: станция, сектор, адрес; на телефоне и на настоящей таблице владельца ещё не проверено
- 2.54: плавное листание по кругу, взмах на карте меняет страницу; настройки RACH, предел скорости, шифрование, RoHC, антенна передачи и причина сбоя хэндовера из родных ICD; жесты на телефоне ещё не проверены
- 2.53: последняя страница — карта: трек по 15 параметрам, импорт площадок и секторов, линия к обслуживающему сектору, подложки, сохранение для Google; на телефоне ещё не проверено
- 2.52: экран без модема только с данными Android; голосовые записи ICD проверены на вызове VoLTE; джиттер и буфер приёма (0x2222 v2)
- 2.51: голос VoLTE из родных записей ICD (на живом вызове не проверено), таймеры соты T300–N311, PDCP UL и ожидание в буфере
- 2.50: функции сети на соте, счётчики мобильности, SRS, PHR, BLER по CRC, DRX, температура RF. ICD+ подтверждён на телефоне (запись 1798109904404). Новые строки 2.50 на телефоне не проверены ([подробно](docs/lte-250-network-features.md)).
- 2.49: родные записи ICD (`0x11`/`0x20`) — источник NSG: мощность, модуляция, MCS, RB, CP DL, TA/RACH, RLC/PDCP DL; ICD+ включён по умолчанию. Вывод 1.35 был ошибочным. На телефоне подтверждено записью 1798109904404 ([подробно](docs/lte-249-native-icd.md)).
- 2.48: приём 2G: RLC Thpt DL, CS Used DL, LLC Errors DL (блоки RLC — записи типа 2, счёт — `0x182e`). На телефоне не проверено. [Подробно](docs/gsm-248-downlink-blocks.md).
- 2.47: счётчики модема по SIM (хэндовер, TAU, Attach, CSFB, потери сети), итог вызова VoLTE; ILM словаря прочерков не закрывает. На телефоне не проверено. [Подробно](docs/lte-247-modem-counters.md).
- 2.46: CP DL (DSP `0x1e9d`), разбор словаря модема; для 5G L1 известны записи, нужна запись в сети 5G. [Подробно](docs/mddb-246.md).
- 2.45: ☰ → «Выход · остановить модем». На телефоне ещё не проверено.
- 2.44: выгрузка словаря модема (☰ → «Словарь модема (MDDB)»). Файл получен, разбор в 2.46.
- 2.43: доли модуляций UL в TDD (DSP `0x19f7`). [Подробно](docs/lte-243-tdd-grant.md).
- 2.42: шесть страниц 5G (`ExpertNr`, `NrScan`; NR RRC и NAS 5GS, на живой сети не проверено), проверка root и автоподключение с настройкой, живой замер без предела 1 ГиБ, RRC State держится в долгом соединении. На телефоне ещё не проверено. [Подробно](docs/nr-242-5g.md).
- 2.41: VxLTE Analysis по двум звонкам VoLTE: голос берётся из счётчиков PDCP (EM 16715) и текста модема, кадры RTP в поток не приходят; ERRC_Meas_Event при отчёте. На телефоне не проверено; нет Latency, SSRC, MOS. [Подробности](docs/lte-241-voice-bearer.md).
- 2.40: пакетные данные 2G — TFI, таймслоты, окно EDGE, MCS UL, ошибки RLC, скорости RLC UL и LLC по своим потокам; C1/C2 в четвертях дБ; RMAC в Signaling, Events и новый график 2G, режим VAMOS ([подробности](docs/gsm-240-packet-flows.md)). Проверено на записях, на телефоне — нет. **Следующий шаг:** raw + live при загрузке через EDGE вместе с фото NSG GPRS Data Metrics, где видны часы с секундами; отдельно — звонок VoLTE.
- 2.39: страницы Events и VxLTE Analysis, ступенчатые графики NSG, метки LTE/EMM/ESM, колонка «SCell 1/2», десятые в Cell Table; исправлены чужая сота у SIM1 и MIPC RAT 0x2000 ([подробности](docs/lte-239-events-volte-charts.md)). На телефоне 2.39 запускалась, страницы 2G открывались сами; VxLTE Analysis не проверена. **Следующий шаг:** запись raw + live во время звонка VoLTE — проверить кадры RTP 16823–16838.
- 2.38: при переходе SIM на 2G или звонке 2G экран сам переключается на страницы 2G в стиле NSG и потом возвращается (`GsmSwitch`, `ExpertGsm`, `GsmView`); новые кадры EM 16479, 16558, 16478, 16473, 16847, 16546 (`EmGsmScan`) ([подробности](docs/gsm-238-screens-switch.md)). На телефоне не проверено; нужна запись звонка 2G на SIM2 или простоя в 2G для C1/C2.
- 2.37: графики больше не рвутся, пока открыто другое приложение (точки копит фоновый поток), паузы до 5 с соединяются; счётчики SR ([подробности](docs/lte-237-charts-sr.md)). На телефоне не проверено.
- 2.36: TAC и ECellID ещё из EM 16680 и 16794, сеть регистрации и полоса PCell; ACK/NACK по PHICH, длительность хэндовера, время включения и работы SCell ([подробности](docs/lte-236-identity-mac.md)). 2.36 работала на телефоне, владелец подтвердил: TAC и ECellID появляются быстро.
- 2.35: по раскладке модема подтверждён UL Hopping; добавлены доля передач в два потока, уровни PDCCH, Path Loss по несущим, RA-RNTI из модема. CP DL в EM нет. На телефоне не проверено. Следующий шаг — список «что ещё можно взять»: TAC/ECI из 16680, SR, PHICH, хэндоверы. [Подробности](docs/lte-235-mdmlayout.md).
- 2.34: раздел модема на телефоне владельца — `modem_a`/`modem_b`, а не `md1img` (отчёт 2.33); добавлен. Работает на телефоне: файл раскладки получен. [Подробности](docs/lte-232-hopping-layout.md).
- 2.33: поиск раскладки кадров модема переделан: 2.32 на телефоне ответила «не найдена». При неудаче сохраняется отчёт `md1_mdmlayout_…_report.txt`, разбор начинать с него. На телефоне не проверено. [Подробности](docs/lte-232-hopping-layout.md).
- 2.32: UL Hopping из EM 16735 и выгрузка раскладки кадров модема. CP DL не найден. На телефоне не проверено. Следующий шаг — получить от владельца файл `md1_mdmlayout_….txt.gz` и по нему назвать неизвестные поля EM. [Подробности](docs/lte-232-hopping-layout.md).
- 2.31: RA-RNTI, номер преамбулы, QCI из текста модема. На телефоне работает; настройки RACH и C-RNTI совпали с NSG, RA-RNTI у NSG прочерк. [Подробности](docs/lte-231-ra-rnti-preamble-qci.md).
- 2.30: сохранение файлов при подключённом модеме, длинная UE Capability. На телефоне не проверено. [Подробности](docs/lte-230-export-capability-tpc.md).
- 2.29: число антенн UL из UE Capability. Журнал 1798016234057: приложение работает, антенны «1», Access Delay показан. UL Hopping не найден. [Что проверено](docs/lte-229-ul-antennas-hopping.md).
- Полевая проверка 2.13 (журнал 1797966872748): RLF и неудачный хэндовер видны на экране и в журнале, битых строк нет. 

## 5. Следующая работа (начать с этого)

**Актуальный список — [docs/SEARCH_LOG.md](docs/SEARCH_LOG.md), «Осталось» и «Что улучшить». Порядок работы — [START_NEW_CHAT.md](../START_NEW_CHAT.md). Что уже есть — [docs/RESULTS.md](docs/RESULTS.md).** Ниже — история плана на 2.x, не задачи.

**Было в работе (2.x):** заполнение n/a по образцу NSG. Что доказано, что кандидат и чего нет — [nsg-gap-sources.md](docs/nsg-gap-sources.md).

1. **История RACH R9/R11 — сделана в 2.11.** Число преамбул, конфликт и интервалы полевой записи с четырьмя R9 повторены в тесте. Остаётся увидеть строки на телефоне и проверить после чтения SIB2, что в 2.12 параметры RACH и Path Loss на постоянных сотах сохраняются между записями.
   Коннектор Google Диска не отдаёт файлы больше 10 МБ. Архивы 1797795888509 и 1797798729851 лежат на Диске ещё и частями `.part000…`; их нужно склеить по порядку. Все 32 больших архива посчитаны в [icd-survey.md](docs/icd-survey.md): прямых ICD-отчётов RACH, модуляции, HARQ и RB в них нет, искать их там больше не нужно ([вывод](docs/lte-missing-sources.md)).
2. **RACH Access Delay — сделан в 2.25 из EM 16715.** (Мощность преамбулы — в 2.24.) UL Antennas — в 2.29. UL Hopping — в 2.32 (случай «On» не записан). Ниже — история поиска в ICD. Точные отчёты словаря, поля и оговорки для этого пункта и пункта 3 — в [lte-missing-sources.md](docs/lte-missing-sources.md); первым делом посчитать их во всех архивах. В имеющихся современных архивах прямые проверенные семейства событий RACH 0x7006/0x7082/0x700C/0x7014/0x7018/0x7581/0x7582 не найдены. Отсутствие в конкретном архиве не доказывает невозможность на устройстве. Проверять точные структуры модема и присутствие новых валидных полных кадров, затем время/единицы. SIB2 — конфигурация; R9/R11 — история, не текущая задержка или мощность. Не подменять сценарием RRC.
3. **MIMO / модуляция / ресурсы.** Найти подтверждённые фактические spatial layers, долю использованных rank 1–4, распределение QAM DL/UL, PRB/RB за одинаковый интервал, PHY HARQ ReTx Rate, UL CA/hopping, CP usage, frame timing, дополнительные PMI. 41 проверенный короткий PDSCH отчёт CC0/CW0 и CSI-метрики не подтверждают эти распределения; доли из 2.17 — это отчёты RI, не выдавать их за фактические слои и не превращать MCS max в QAM usage. Сравнить с открытой документацией схем MTK и 3GPP; NSG использовать как ориентир поля и семантики, не как доказательство конкретного ID.
4. **Стабильность и полнота.** Сначала сравнить имеющиеся RAW/live/UI/LTE отчёты, классифицировать для каждого n/a: не пришёл, обрезан RAW, декодер не поддерживает версию, неоднозначная SIM/CC, поле потеряно экспортом, срок давности или ошибка UI. Подтверждённые предыдущие значения хранить с исходным временем только в том же контексте. Доказывать смену соты/эпоху и не смешивать SIM. Одинаковые фиксированные позиции строк и графиков, неизвестное n/a, ноль как реальный ноль.
5. **GSM/WCDMA дальнейшее расширение** после устойчивого LTE: параметры по стандартам и собственным трассам, без выдуманных заполнений. 5G владелец попросил предусмотреть (2.42): [docs/nr-242-5g.md](docs/nr-242-5g.md).

Полезные публичные ориентиры: [NSG](https://www.qtrun.com/eng/nsg/), [RACH](https://www.qtrun.com/help/LTERACHandVoLTEAnalysis.html), [LTE Cell Table](https://www.qtrun.com/help/LTECellTable.html), [ELT/MACE vocabulary](https://github.com/woodstone10/mediatek_elt_log_analysis-python), [EngineeringMode](https://github.com/LinkBoi00/EngineeringMode), [MobileInsight](https://github.com/mobile-insight/mobileinsight-core), [3GPP TS 36.331](https://www.etsi.org/deliver/etsi_ts/136300_136399/136331/14.18.00_60/ts_136331v141800p.pdf), [TS 36.321](https://www.etsi.org/deliver/etsi_ts/136300_136399/136321/14.08.00_60/ts_136321v140800p.pdf). Чужая схема Qualcomm/Samsung или другой MTK не доказывает применимость к P34.

## 6. Проверка, сборка и передача

```bash
git clone --branch radio-lab https://github.com/Ceragon80/HardScan.git
cd HardScan
git status --short
git log -1 --oneline
cd mtk-radio-lab
python3 tests/session_test.py
ANDROID_ALL=/path/android-all.jar sh tools/offline/run.sh /private/path/raw-session.bin.gz /private/path/replay.jsonl
# Локальные сборки: JDK 21, Android Platform 35, Build Tools 35.0.0, NDK 27.3.13750724
bash build.sh
```

`tools/offline/LiveRaw.java` и `GraphPreview.java` — прогон через тот же декодер и рисунок интерфейса; полная команда в разделе 5 HANDOFF. Все тесты CI в `build.sh`. Для нового релиза: проверить актуальную ветку; минимальный патч и тесты; обновить versionCode/versionName; сохранить результат в документацию; commit + push (ветка radio-lab по принятому рабочему процессу владельца). Дождаться именно workflow MTK Radio Lab APK, проверить CI и подпись сравнением с текущей. Не выдавать APK другого приложения HardScan. Ключи подписи не читать и не переносить в репозиторий. Локальный debug APK не заменяет штатный подписанный файл.

Сырые записи и словари конкретной прошивки — частные источники; не отправлять в публичную ветку. В новом чате сначала искать ранее выгруженные данные в подключённом Google Диске; если доступ отсутствует, запросить только конкретный нужный уже существующий файл. Приватные ссылки на записи передаются владельцем в его чате. При необходимости нового эксперимента — сформулировать один короткий замер с нужной SIM и точно указанным ожидаемым отчётом. Разделять результаты полевых замеров, синтетических тестов и CI.

## 7. Правила работы

Работать автономно; сначала использовать существующий словарь и логи, затем первичные открытые источники. Для сложного анализа применять доступную Astra 6.3 как независимого проверяющего, при отказе — наиболее сильную доступную модель (например Astra 6.2); не утверждать использование недоступной модели. Codex — для изменений и тестов. Не удалять уже расшифрованные параметры. SIM 1/2 закреплены сверху; 12 LTE-панелей, «Обзор» и «Несущие» сохраняются. Каждому параметру фиксированное место, подпись и единицы. Параметры, которые ещё не доказаны, показывать как n/a, а не угадывать. Исторические значения с возрастом не выдавать за свежие и не добавлять в новый экспорт. Обновлять этот файл и соответствующий профильный документ при каждом существенном результате; историю в HANDOFF/README сохранять.
