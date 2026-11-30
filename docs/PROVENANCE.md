# Provenance / Происхождение компонентов

ByeDPI Smart — производное проекта ByeByeDPI (GPL-3.0). Нативные компоненты
подключаются по точным коммитам (см. `scripts/fetch-deps.sh`), сборка
воспроизводима.

| Компонент | Репозиторий | Точный коммит | Лицензия | Назначение |
|---|---|---|---|---|
| ByeByeDPI | https://github.com/romanvht/ByeByeDPI | master, v1.8.2 (ветка на 2026-11-26) | GPL-3.0 | Kotlin-слой сервисов/VPN, каталог 57 стратегий, утилиты, методика тестирования |
| byedpi | https://github.com/hufrea/byedpi | `ba532298de7b28cfe854aea83d061369d13ca290` | MIT | Нативный SOCKS5-движок (libdpiclient) |
| hev-socks5-tunnel | https://github.com/heiher/hev-socks5-tunnel | `4d6c334dbfb68a79d1970c2744e62d09f71df12f` | MIT | tun2socks (libhev-socks5-tunnel) |
| hev-socks5-core | https://github.com/heiher/hev-socks5-core | `4be2e62` | MIT | SOCKS5-ядро hev (субмодуль hev-socks5-tunnel) |
| hev-task-system | https://github.com/heiher/hev-task-system | `8d83bbb` | MIT | Система корутин hev (субмодуль) |
| lwip | https://github.com/heiher/lwip | `07dbf16` | BSD-3-Clause | Стек TCP/IP lwIP (субмодуль) |
| yaml | https://github.com/heiher/yaml | `efa3611` | MIT | libyaml (субмодуль) |

Слой Kotlin перенесён с адаптацией: пакет `io.github.romanvht.byedpi` →
`com.byedpi.smart`, классический Views-UI заменён на Jetpack Compose
Material 3, Proxy Test заменён на интеллектуальный оптимизатор
(`optimizer/`, `measure/`, `adaptive/`). Нативный код движка не изменялся;
изменены только JNI-обёртки (`app/src/main/cpp/byedpi-jni.c`,
`app/src/main/cpp/hev-jni.c`) для соответствия новому имени пакета.

Полный текст лицензий: `LICENSE` (GPL-3.0, приложение), `THIRD_PARTY_NOTICE.md`.
