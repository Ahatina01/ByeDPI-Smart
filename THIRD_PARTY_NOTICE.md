# THIRD-PARTY NOTICES

ByeDPI Smart включает следующие компоненты сторонних разработчиков
(точные коммиты и назначение см. в `docs/PROVENANCE.md`):

## ByeByeDPI — GPL-3.0
Copyright (C) romanvht и авторы проекта ByeByeDPI
<https://github.com/romanvht/ByeByeDPI>
Использованы: слой сервисов/VPN-движка, каталог из 57 стратегий, утилиты,
методика тестирования. Производное произведение распространяется на
условиях GPL-3.0 (см. `LICENSE`).

## ByeDPIAndroid — GPL-3.0
Copyright (C) dovecoteescapee и авторы ByeDPIAndroid
<https://github.com/dovecoteescapee/ByeDPIAndroid>
Родительский проект ByeByeDPI.

## byedpi — MIT License
Copyright (c) 2024 hufrea
<https://github.com/hufrea/byedpi>
Нативный SOCKS5-движок с методами обхода DPI. Включён без изменений,
коммит `ba532298de7b28cfe854aea83d061369d13ca290`.

```
Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
```

## hev-socks5-tunnel — MIT License
Copyright (c) 2022 hev
<https://github.com/heiher/hev-socks5-tunnel>
tun2socks-туннель, коммит `4d6c334dbfb68a79d1970c2744e62d09f71df12f`.
Текст лицензии MIT — как выше.

## hev-socks5-core — MIT License
Copyright (c) hev
<https://github.com/heiher/hev-socks5-core>
Субмодуль hev-socks5-tunnel, коммит `4be2e62`.

## hev-task-system — MIT License
Copyright (c) hev
<https://github.com/heiher/hev-task-system>
Субмодуль hev-socks5-tunnel, коммит `8d83bbb`.

## lwip — BSD-3-Clause
Copyright (c) Swedish Institute of Computer Science (форк heiher/lwip)
<https://github.com/heiher/lwip>
Стек TCP/IP, субмодуль hev-socks5-tunnel, коммит `07dbf16`.
Полный текст лицензии поставляется вместе с исходниками lwip
(файл LICENSE в `app/src/main/jni/hev-socks5-tunnel/third-part/lwip`,
загружается скриптом `scripts/fetch-deps.*`).

## libyaml (heiher/yaml) — MIT License
Copyright (c) 2017-2022 Ingy döt Net и авторы libyaml
<https://github.com/heiher/yaml>
Субмодуль hev-socks5-tunnel, коммит `efa3611`.

## kavl — MIT License
Copyright (c) 2018 Attractive Chaos (в составе исходников byedpi).

## Прочее
AndroidX, Jetpack Compose, Material Components, Gson — лицензии Apache-2.0;
kotlinx-coroutines — Apache-2.0.
