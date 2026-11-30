# ByeDPI Smart

[English](README-en.md)

**ByeDPI Smart** — Android-приложение для обхода DPI с **интеллектуальным
автоматическим подбором конфигураций ByeDPI** для стабильной и быстрой работы
YouTube. Улучшенная версия [ByeByeDPI](https://github.com/romanvht/ByeByeDPI):
движок и VpnService оригинала сохранены, добавлены измеримые метрики,
автовыбор стратегии, профили сетей и адаптивный мониторинг.

> Приложение **не является VPN**: весь трафик обрабатывается локально,
> ничего не отправляется на удалённые серверы, трафик не шифруется,
> IP не скрывается, HTTPS не расшифровывается.

## Возможности

- **Автоматический подбор** 57 стратегий ByeDPI: измеряются задержка
  соединения, TTFB, пропускная способность и стабильность; лучшая
  конфигурация применяется автоматически (алгоритм — `docs/ALGORITHM.md`).
- **Адаптация к сети**: профили для Wi-Fi и мобильной сети; при
  подключении применяется проверенная конфигурация, при деградации —
  откат на предыдущую рабочую, затем повторная оптимизация (с
  гистерезисом и защитой батареи).
- **Мониторинг без прерывания воспроизведения**: зонды доступности
  YouTube через активный туннель; переключение конфигурации
  откладывается, пока идёт активный стрим.
- **Экономия трафика**: жёсткий бюджет автотеста — ≤15 МБ (полный,
  Wi-Fi) / ≤4 МБ (лёгкий, мобильные сети по умолчанию).
- Полный **ручной режим** (аргументы командной строки ByeDPI),
  фильтр приложений (белый/чёрный список), локальный прокси-режим.
- Jetpack Compose + Material 3, **русский и английский**, светлая и
  тёмная темы, dynamic color (Android 12+).
- **Приватность**: всё локально; без аналитики, телеметрии, рекламы,
  root, пользовательских сертификатов; история посещений не хранится.

## Сборка APK

### Вариант 0 — полностью автоматическая публикация и получение APK

Скрипт `scripts/publish-to-github.ps1` делает всё сам: создаёт приватный
репозиторий, загружает все файлы проекта через Git Data API (без git),
запускает CI, ждёт сборку и скачивает артефакты в `ByeDPI-Smart/artifacts/`.

Требуется токен GitHub с правом `repo` (classic PAT) — он читается только
из переменной окружения, никуда не передаётся и не логируется:

```powershell
# выполните на своей машине (PowerShell 5.1+)
$env:GITHUB_TOKEN = "<ваш токен>"
.\scripts\publish-to-github.ps1
```

Скрипт можно проверить перед запуском: он не содержит сетевых адресов,
кроме `api.github.com`, и не изменяет файлы проекта (только читает их и
скачивает артефакты).

### Вариант 1 — GitHub Actions (вручную, без установки чего-либо)

1. Создайте репозиторий на GitHub и загрузите туда содержимое папки
   `ByeDPI-Smart`. **133 файла переносить по одному не нужно:** в Chrome/Edge
   папка `ByeDPI-Smart` перетаскивается на страницу *Add file → Upload files*
   целиком — структура сохранится.
2. Вкладка **Actions** → workflow **Build APK** запустится автоматически.
3. По завершении скачайте артефакты:
   - `apk-debug-universal` — универсальный debug-APK, готов к установке;
   - `apk-debug-abi` — APK по архитектурам (armeabi-v7a, arm64-v8a, x86);
   - `apk-release-universal-unsigned` — release без подписи;
   - `gradle-wrapper-jar` — `gradle-wrapper.jar` для локальной сборки.

### Вариант 2 — локальная сборка

Требуется: **JDK 17** и **Android SDK** (Platform 36, Build-Tools,
**NDK 27.1.12297006**, **CMake 3.22.1**). WSL не нужен.

Проще всего поставить Android Studio (она подтянет всё сама); либо
установить [commandline-tools](https://developer.android.com/studio#command-line-tools-only) и
выполнить `sdkmanager "platforms;android-36" "build-tools;36.0.0"
"ndk;27.1.12297006" "cmake;3.22.1"`.

```bash
# 1) скачать нативные зависимости по точным коммитам (без git)
scripts/fetch-deps.sh        # Windows: scripts\fetch-deps.bat

# 2) собрать
gradlew assembleDebug         # Linux/macOS
gradlew.bat assembleDebug     # Windows

# APK появится в app/build/outputs/apk/debug/
```

> В репозитории нет `gradle/wrapper/gradle-wrapper.jar` (бинарный файл).
> Либо возьмите его из артефакта `gradle-wrapper-jar` CI, либо используйте
> локально установленный Gradle 8.14.3 напрямую: `gradle assembleDebug`.

### Подпись release-APK

```bash
keytool -genkey -v -keystore byedpi-smart.jks -keyalg RSA -keysize 2048 \
        -validity 10000 -alias byedpi-smart
gradlew assembleRelease
# неподписанный APK: app/build/outputs/apk/release/*-universal-unsigned.apk
$ANDROID_HOME/build-tools/36.0.0/apksigner sign \
        --ks byedpi-smart.jks --out ByeDPISmart-release.apk \
        app/build/outputs/apk/release/app-universal-release-unsigned.apk
```

Debug-APK подписан автоматически и сразу устанавливается на телефон
(`adb install app-universal-debug.apk`).

## Запуск тестов

```bash
gradlew test          # unit + интеграционные (JVM)
```

Подробности покрытия — в `docs/TEST_REPORT.md`.

## Использование

1. Установите APK, откройте приложение, нажмите **Подключить** и
   разрешите VPN.
2. Если включён **Авто**-режим (по умолчанию), при подключении
   запустится подбор стратегии; прогресс виден на главном экране и в
   уведомлении (там же кнопка «Остановить»).
3. После подбора лучшая конфигурация применяется автоматически и
   запоминается для текущей сети. Метрики на главном экране — реальные
   измерения через активный туннель.
4. **Ручной режим**: выключите «Авто», впишите аргументы ByeDPI в
   настройках (или примените любую строку из «Результатов»).
5. Для экономии трафика на мобильной сети включите «Лёгкий тест».

## Структура проекта

```
app/src/main/java/com/byedpi/smart/
  core/       JNI-обёртки движка (перенос ByeByeDPI)
  services/  VPN/прокси-сервисы, пул воркеров, OptimizerService
  data/      модели данных
  utility/   утилиты (перенос)
  measure/   измерения: SOCKS5→TCP→TLS→HTTP, бюджет трафика
  optimizer/ каталог стратегий, конвейер стадий, оценка, пулы
  adaptive/  профили сетей, мониторинг, гистерезис, PlaybackGuard
  ui/        Jetpack Compose Material 3
```

## Лицензия

GPL-3.0 (см. `LICENSE`). Прежде всего это производное
[ByeByeDPI](https://github.com/romanvht/ByeByeDPI) (GPL-3.0); нативные
компоненты — MIT/BSD с атрибуцией (`THIRD_PARTY_NOTICE.md`,
`docs/PROVENANCE.md`).
