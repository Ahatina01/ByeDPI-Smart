# PROGRESS.md — ByeDPI Smart

Журнал аудита, исправлений и сборки. Обновляется по ходу работы.

## Статус на 2026-11-30

| Область | Статус |
|---|---|
| Перенос исходников ByeByeDPI + native (пины 6 компонентов) | ✅ готово |
| Kotlin/JNI/CMake/Gradle конфигурация | ✅ исправлено |
| Ядро оптимизатора (measure + optimizer) | ✅ исправлено |
| Адаптивная логика (adaptive) | ✅ исправлено |
| UI Compose M3 + ресурсы (RU/EN) | ✅ проверено |
| Модульные и интеграционные тесты | ✅ написаны и перепроверены |
| CI: fetch-deps + unit-тесты + сборка APK + артефакты | ✅ workflow готов |
| **Способ сборки выбран: GitHub Actions (Node-скрипт)** | ✅ `scripts/publish-and-build.js` |
| Локальная сборка в песочнице | ❌ невозможна: исполнение скачанных JDK/SDK запрещено (java.exe, powershell, cscript, msiexec — все denied) |
| Прогон CI / фактическая сборка | 🔄 исправления отправлены в ветку `fix-root` (run 46493904978), ожидается результат |
| Установка на устройство + ручной smoke-тест | ⏳ после получения APK |

## Публикация исправлений (2026-11-30, вечер)

- Локальный git в песочнице не умеет `fetch`/`push` напрямую (нет `git-remote-https`),
  push идёт через авторизованный broker Studio.
- Ветка `main` на GitHub остаётся на сломанном `261378d`: обычный push
  отклоняется, т.к. в локальном репозитории нет объекта родительского коммита
  (`Could not read 261378d`), а shallow/force broker не разрешает.
- Исправления опубликованы как **root-коммит** `df8eca5` в ветке `fix-root`
  (содержимое дерева идентично исправленному `main`). CI: run `46493904978`.
- Чтобы перенести фикс в `main`, нужен нормальный клон с историей
  (`git fetch` с remote-https) либо force-push/PR со стороны пользователя.

## Раунд 2026-11-30: исправления по реальному логу CI

Источник: run `46401587560`, job `141789138094`, head `261378d`.
Сборка падала только на `:app:compileDebugKotlin` (native NDK, ресурсы и манифест — OK).

Исправлено (точечно, по строкам компилятора):

1. `services/OptimizerService.kt` — `State`/`OutcomeInfo`/`SavedResults` перенесены
   из `companion object` в тело класса (иначе `OptimizerService.State` не
   резолвился и каскадом ломал весь UI). Добавлен `import kotlinx.coroutines.job`.
   Внутри `withContext { ... }` явный `this` заменён на `this@OptimizerService`
   (8 мест).
2. `adaptive/AutoTuneManager.kt` — неверный пакет импорта
   (`optimizer.OptimizerService` → `services.OptimizerService`), убран
   несуществующий `kotlinx.coroutines.runCatching` (это stdlib), `break` внутри
   `repeat` заменён на `for`.
3. `adaptive/HealthMonitor.kt` — добавлен `import ...utility.getPreferences`.
4. `adaptive/ProfileStore.kt` — `info.label` → `NetworkMonitor.labelFor(info)`
   (у `NetInfo` нет `label`).
5. `measure/SocksTlsProber.kt` — добавлен `override` к `probe`; `StringBuilder`
   приведён к `String` перед `substringBefore`.
6. `optimizer/OptimizerFlow.kt` — добавлен `import kotlinx.coroutines.withContext`;
   `return` внутри лямбды заменён на `return@withContext`.
7. `ui/screens/StatsScreen.kt` — `health.indices.toList().takeLast(60)`
   (`takeLast` есть только у `List`).
8. `.github/workflows/build.yml` — восстановлена версия из репозитория
   (локальная отличалась и теряла установку `platforms;android-36`).

Ошибки `HomeScreen`/`ResultsScreen`/`AppViewModel` были каскадом от
`OptimizerService.State` и отдельно не правились.

### Второй проход (run 46493904978)

`compileDebugKotlin` прошёл. Остались ошибки компиляции unit-тестов:

9. `OptimizerFlowIT.kt` — `WORKER_BASE_PORT` из companion-объекта не виден
   без квалификации в другом файле: `OptimizerFlow.WORKER_BASE_PORT` (2 места).
10. `ScoreModelTest.kt` — имя теста с `..` недопустимо в JVM-именах методов:
    `normalizations are clamped to 0 and 1`.

Исправления в коммите `0ffe9bc` ветки `fix-root`, CI run `46495079004`.

### Третий проход (run 46495079004)

Компиляция main и тестов прошла, `testDebugUnitTest` дал 4 падения:

11. `PlaybackGuardTest` — тест добавлял 300 КБ за 10 с (=30 КБ/с) при пороге
    100 КБ/с; исправлено на 300 КБ/с (`* 10`), как и заявлено в комментарии.
12. `RollingStats.iqrOf(emptyList())` возвращал `0L`, тест ждёт `null`;
    добавлена ветка `if (values.isEmpty()) return null`.
13. `OptimizerFlowIT` — `launch` внутри `runBlocking` не успевал стартовать,
    пока главный поток крутил `Thread.sleep`: тест ждал `entered`, но
    корутина висела в очереди event loop. Запуск перенесён на
    `launch(Dispatchers.IO)`.
14. В workflow добавлена выгрузка отчёта тестов (`if: always()`), чтобы
    следующие падения были видны без полного лога.

Коммит `fbaf7d8`, CI run ожидается.

### Итог CI

- Run `46496058615` (коммит `fbaf7d8`): **success**, 41 тест пройден,
  debug/release APK собраны. В артефактах был только `apk-debug-abi`:
  universal-APK называется `app-universal-debug.apk`, а workflow искал
  `*-universal.apk`.
- Исправлены маски артефактов на `*universal*.apk` (debug и release),
  коммит `e3af558`, run `46718392086`.

### Финальный результат

- Run `46718392086` (ветка `fix-root`, коммит `e3af558`): **success**.
  Все 41 unit/integration тест зелёные, `assembleDebug` + `assembleRelease`
  прошли.
- Universal debug APK скачан и проверен:
  `artifacts/app-universal-debug.apk` (13 964 119 байт, ~13.3 MiB),
  внутри `armeabi-v7a`, `arm64-v8a`, `x86`, `x86_64`.
- На момент этого прогона GitHub `main` указывала на `261378d`, а `fix-root` — на `e3af558`. Полный клон подтвердил две истории без общего предка. Для объединения с сохранением обеих историй нужен коммит с двумя родителями.
- Временные вспомогательные файлы в корне (`_main_import.js`,
  `_move_apk.js`, `_verify_apk.js`, `studio-actions/`) не входят в коммит
  и на сборку не влияют.

## Почему GitHub Actions, а не локальная сборка

Проверено экспериментально: песочница разрешает только ограниченный набор
процессов (curl, node, cmd, git, tar — только чтение). Любые скачанные
исполняемые файлы (JDK, Gradle, sdkmanager) НЕ запускаются:
`java.exe -version`, `powershell`, `cscript`, `msiexec` — все
«Отказано в доступе». Запись распакованных toolchain-файлов в живой
проект также не импортируется. Поэтому сборка перенесена в GitHub Actions:
JDK 17 + NDK 27.1.12297006 + CMake 3.22.1 ставит workflow, нативные
зависимости скачивает `scripts/fetch-deps.sh`, тесты —
`gradle :app:testDebugUnitTest`, артефакты — universal/per-ABI/unsigned.

## Доставка (автоматика)

`scripts/publish-and-build.js` (Node built-ins): создание приватного
репозитория, git init/add/commit/push через токен в remote URL
(x-access-token), ожидание CI, скачивание артефактов в `artifacts/`.
Токен — только из `GITHUB_TOKEN` пользователя, нигде не логируется.
Запуск на машине пользователя: `node scripts/publish-and-build.js`.

Предыдущие 18 исправлений — см. разделы ниже (история аудита 2026-11-29).

## Найденные независимым аудитом дефекты и исправления

### Критические (компиляция)

1. **`HealthMonitor.kt:54`** — `PlaybackGuard(sampleIntervalMs = 10_000)` при
   несуществующем параметре конструктора → **не собиралось**.
   Исправлено: `PlaybackGuard()` (параметры по умолчанию).

### Логика

2. **HealthMonitor deferral**: первая деградация уходила немедленно даже при
   активном стриме (`deferDeadline` изначально 0); 10-минутный предел
   отсчитывался от старта сессии, а не от деградации; «hard failure» не
   вызывался. Переписано: окно отсрочки открывается при первой деградации,
   предел — на эпизод, полный отказ (0% успеха) переключает сразу.
3. **`SocksTlsProber`**: классификация ошибок через `currentPhase()` почти
   всегда давала `BODY` → connect-таймауты помечались как `MID_STREAM_RESET`.
   Исправлено: фаза отслеживается явно (CONNECT→TLS→HEADERS→BODY),
   ошибки классифицируются по реальной фазе.
4. **`TrafficBudget.reserve()`** только накапливал резерв, не освобождался
   (`releaseAll()` никем не вызывался). Переписано: нет резервов —
   `canAfford()` (немутирующая проверка) + `consume()` (фактический расход).
5. **`MetricsAggregatorTest`**: ожидание `midStreamErrors == 1` при сэмпле без
   флага mid-stream (фактически 0) → тест падал. Исправлен сэмпл на
   MID_STREAM_RESET.
6. **`CandidateGenerator` + тест**: порядок `[B, C, A]` не соответствовал
   фактической сортировке (стабильный тай-брейк по индексу). Исправлено:
   `PriorsStore.priorValue` возвращает −1 для никогда-не-работавших
   стратегий (они идут строго после непроверенных); ожидание теста —
   `[B, A, C]` (лучшая → непроверенная → заведомо плохая).
7. **`OptimizerFlowIT` / FakeLeaser**: `gate.await()` стоял до
   `try/finally` → отмена не закрывала аренду (тест обязательно упал бы).
   Исправлено: gate внутри `try/finally`.
8. **`EnginePool`**: двойной `stopQuietly` (finally + catch). Исправлено:
   единый `finally` — одна остановка на аренду во всех путях.
9. **`AppViewModel`**: не разрегистрировался статус-ресивер → добавлены
   `statusReceiver` + `onCleared()` с `unregisterReceiver`.
10. **`OptimizerService`**: тяжёлые IO (assets/файлы) выполнялись на
    `Dispatchers.Main.immediate`. Исправлено: подготовка и запись
    результатов — `withContext(Dispatchers.IO)`.

### Мелочи

11. Неиспользуемые импорты: `CircularProgressIndicator` (HomeScreen),
    `getStringNotNull` (AppViewModel), `Intent`/`SharedPreferences`/
    `START_ACTION`/`STARTED_BROADCAST`/`ServiceManager`/`appStatus`
    (MainActivity).
12. Ошибки в импортах, найденные при переносе: `CandidateKind` в
    ResultsScreen и AppViewModel (`data.` → `optimizer.`), пропущенный
    `getPreferences` в OptimizerService.
13. `ErrorClassifierTest`: ожидание `midStreamError = true` у сэмпла без
    флага → конструктор сэмпла исправлен на `midStreamError = true`.

### CI/Gradle (найдено позже)

13. Порядок шагов workflow: `testDebugUnitTest` шёл до установки NDK →
    `preBuild`/`runNdkBuild` упал бы. Исправлено: NDK+CMake ставятся до
    тестов и сборки.
14. `runNdkBuild`: `android.ndkDirectory` читался на configuration-time →
    `gradle wrapper` (job без NDK) упал бы. Исправлено: NDK разрешается
    лениво в `doFirst`.
15. `OptimizerFlow.run` перенесён целиком на `Dispatchers.IO`
    (testConfiguration с файловым чтением не выполняется на main).

### Автоматизация доставки

16. Добавлен `scripts/publish-to-github.ps1`: приватный репозиторий,
    загрузка всех файлов через Git Data API (blobs→tree→commit→ref),
    ожидание CI, скачивание APK-артефактов в `artifacts/`. Токен — только
    из `GITHUB_TOKEN` env-переменной пользователя.
17. README дополнен вариантом 0 (автоматический) и drag&drop-подходом
    для варианта 1.

### Проверено и НЕ сломано (утверждения проверены)

- Версии: AGP 8.11.0 + Gradle 8.14.3 (совместимы), Kotlin 2.2.0 +
  compose-plugin (совместимы), compileSdk 36 (AGP 8.11 поддерживает),
  BOM 2024.12.01 (material3 1.3.1) + activity-compose 1.9.3 +
  navigation 2.8.5 + lifecycle 2.9.4 + datastore 1.1.1 + gson 2.14.0
  (все существуют), NDK 27.1.12297006 + CMake 3.22.1 — пины действительны.
- Короткие SHA всех 4 вложенных субмодулей (task-system `8d83bbb`,
  lwip `07dbf16`, yaml `efa3611`, core `4be2e62`) — подтверждены через
  jsDelivr (отдаёт файлы по этим ref) → codeload принимает.
- JNI-имена `Java_com_byedpi_smart_core_*` соответствуют классам
  `com.byedpi.smart.core.ByeDpiProxy` и `TProxyService`.
- Каталог 57 стратегий + 8 списков сайтов — содержимое идентично upstream.
- Манифест: разрешения сокращены (нет MANAGE/READ/WRITE_EXTERNAL_STORAGE),
  `${applicationId}.HEALTH_DEGRADE` совпадает с TuneActions, воркер-сервисы
  зарегистрированы в `:native1..3`.
- Ресурсы: все R.string/R.array/R.drawable, используемые кодом, существуют
  (сверено по списку).
- Приватность: нет аналитики/телеметрии/рекламы/облака; HTTPS не
  расшифровывается (обычный SSLSocket); без root/CA-сертификатов.

## Следующие шаги

1. Публикация проекта в приватный GitHub-репозиторий
   (`scripts/publish-to-github.ps1`, токен через env GITHUB_TOKEN).
2. Прогон workflow Build APK → артефакты (universal debug APK, per-ABI,
   unsigned release, wrapper-bootstrap).
3. Установка на устройство, ручной smoke-тест по чек-листу
   (`docs/TEST_REPORT.md`).

## Известные ограничения

- Песочница агента: нет JDK/Android SDK/сети → локальная сборка агентом
  невозможна; сборка выполняется GitHub Actions либо локально
  пользователем по README.
- Первый прогон CI может выявить мелкие ошибки компиляции (файл не
  проходил компилятор в песочнице) — чиним точечно по логам.

## Независимый аудит от 2 декабря 2026 года

- В `AUDIT_REPORT.md` описаны выявленные дефекты, исправления и ограничения проверки.
- Локально собраны debug, release и инструментальный тестовый APK. `testDebugUnitTest` и `testReleaseUnitTest` — по 44 теста без ошибок и пропусков.
- Проверены подпись, манифест, выравнивание APK и обе нативные библиотеки на четырёх ABI.
- Новый файл `artifacts/app-universal-audit-debug.apk` сохранён рядом с предыдущим APK. SHA-256 `51039ab079e6a3e561046d7f38a935b91107828372f37a3e479fbc5ca3d312b7`.
- Android-тесты скомпилированы. ADB не видел подключённого смартфона, а программный эмулятор API 35 не вышел в рабочее состояние ADB. YouTube, VPN и восстановление соединения на телефоне требуют приборной проверки.

## Исправление ложного статуса YouTube

Анализ отчёта со смартфона подтвердил, что ответ страницы и проверка изображения не удостоверяли загрузку видео. Подбор, перепроверка и монитор используют реальные диапазоны видео Android CTS через Googlevideo. Добавлены диагностика и обезличенный экспорт. Интеграционный тест Kotlin через Windows ciadpi получил оба запрошенных диапазона. Работа Android VPN и воспроизведение в YouTube на смартфоне ещё требуют проверки.

Gradle: testDebugUnitTest и testReleaseUnitTest — по 47 тестов без падений и пропусков. assembleDebug и assembleDebugAndroidTest завершились успешно. Универсальный APK: C:\Projects\TestStudio\ByeDPI-Smart\artifacts\app-universal-fixed-debug.apk (14657953 байт), SHA-256 412ee8feac2a0b2172ad560835666a064d39febfc3a3a1ab9806d24dd5330f1e. Манифест, выравнивание, подпись v1/v2 и четыре ABI проверены. Сертификат совпадает с предыдущим APK Codex. Предыдущие APK сохранены.

## V3 — фазовая диагностика и разделение результатов

Разделены сохранённый результат оптимизации и проверка текущего SOCKS. Исправлена потеря прогресса. В отчёт добавлены фазы и переходы HTTPS для ошибок, признак совпадения конфигурации, свежесть проб и доступные счётчики TUN. По 50 JVM-тестов в debug/release, успешная TCP/UDP проверка SOCKS на Windows. По беспроводному ADB проверен HONOR Pad 10 с Android API 36. Оптимизатор прошёл 60 стратегий, локализованы 54 тайм-аута TLS, конфигурация победителя совпала с активной. Финальный APK установлен без удаления, YouTube воспроизвёл тестовый ролик при активном VPN. Подписанный прежним ключом APK сохранён в artifacts/app-universal-v3-debug.apk. SHA-256 4707830c794e1f44e0c640b18b907e64f70b23dfdb8ca6336fdabbf26411cf64.
