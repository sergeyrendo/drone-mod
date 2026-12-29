KVN FPV для Minecraft 1.21.1
============================

Установка
---------

Нужны Java 21 и NeoForge 21.1.268 для Minecraft 1.21.1.
Для клиента скопируйте четыре JAR из build/mods-universal в папку mods игры.
Для локальной сборки одной платформы используйте build/mods.
Для выделенного сервера нужны KVN, SnAssets Particles и Advanced Fire System.
Обновите KVN на обеих сторонах одновременно.
Сборка universal содержит нативные библиотеки для Windows x64,
Linux x64 и ARM64, macOS Intel и Apple Silicon. Ставьте только один
JAR KVN. Версия сетевого протокола KVN — 30.

В тестовой сборке Windows с Voxy и Just Zoom используйте комплект из её
папки mods без второй копии Sodium. Список звуков есть в docs/blast-audio.md.

ПВО «Панцирь-С1» можно получить командой /give @s kvn:pantsir_s1.
Звуки пушек Live встроены в KVN. Отключите старые ресурспаки
KVN-Pantsir-Cannons, чтобы они не заменяли встроенные звуки.
Управление, настройка подвески и проверки описаны в docs/pantsir.md.

F6 меняет режим полёта, F7 открывает телеметрию пилота.
Управление и аналоговые пульты описаны в docs/controls.md.
Параметры, результаты тестов и допущения собраны в docs/flight.md.
Инструкция по сборке для пяти платформ находится в docs/build.md.

Обязательные моды ставятся отдельными файлами.

* Xaero's Minimap 26.6.0 для NeoForge 1.21.1, только на клиенте
  https://modrinth.com/mod/1bokaNcj/version/irjR7dHk
* SnAssets Particles 1.0.1 или 1.0.3 на клиенте и сервере
  https://modrinth.com/mod/3w6lq0GG/version/LyEE9aSZ
* Advanced Fire System 1.0.0 на клиенте и сервере
  https://www.curseforge.com/minecraft/mc-mods/advanced-fire-system/files/10119886

Снаряды SkyRanger могут поджигать горючие блоки при прямом попадании.
При выключенном doFireTick снаряды не поджигают блоки. Распространение
огня и обугливание зависят от настроек Advanced Fire System.

TaCZ 1.2.0-hotfix2 используется для проверки совместимости в runClient.
Для обычной игры он необязателен.
https://modrinth.com/mod/SzzJttH8/version/ynVt8gti

Нативная библиотека Rust уже находится внутри JAR KVN. Игроку не нужны
Cargo, компилятор или ручная установка DLL. Minecraft извлекает библиотеку
в каталог временных файлов JVM при загрузке мода.

Новая версия сохраняет идентификаторы kvn. Для вложенных предметов в
барабане и видеоустройствах предусмотрена конвертация данных 1.20.1.
Перед переносом целого мира сделайте резервную копию. Старые моды Forge
1.20.1 в папку mods для NeoForge 1.21.1 переносить не нужно.

Сборка
------

Понадобятся JDK 21, стабильная версия Rust с Cargo и системный линковщик
для целевой платформы. Для Windows можно использовать Rust GNU x64
с MinGW или стандартный Rust MSVC с инструментами сборки Visual Studio.
Gradle 9.2.1 загружается через Wrapper. При первой сборке нужен интернет.

В PowerShell из корня проекта выполните

    .\kvn.bat build prepareMods
    .\kvn.bat runGameTestServer
    .\kvn.bat runClient

kvn.bat ищет JDK 21 и Rust в .gradle/tools текущего проекта, затем
использует JAVA_HOME и PATH. При обычной установке инструментов подойдут
также .\gradlew.bat на Windows и sh gradlew на Linux и macOS.

* build компилирует Rust в режиме release, собирает JAR в build/libs
  и выполняет тесты Cargo и Java с проверкой JNI на упакованном JAR.
* prepareMods собирает мод и три зависимости для клиента в build/mods.
* runGameTestServer проверяет игровые сущности и их сохранение в
  тестовом мире build/gameTestServer. В релизный JAR тесты не входят.
* runClient запускает клиент разработчика. Для запуска без TaCZ
  добавьте параметр -PwithoutTacz. На Windows есть runTestClient.bat.
* runServer запускает обычный выделенный сервер разработчика.

Структура
---------

В native/src находятся физика полёта, модель повреждений, геометрия
корпусов, пересечения, подвеска, приводы, сканирование, сопровождение,
баллистика, обработка ввода, расчёт анимаций, камеры, звука двигателя
и затенения карты.
Версии jni-sys, glam, serde и serde_json закреплены в native/Cargo.lock.
Профили дронов находятся в native/src/flight/profiles.

В src/main/java/dev/kvn остаются регистрация NeoForge, сущности, доступ
к миру, инвентари, компоненты предметов, сетевые сообщения, миксины,
вызовы рендерера и связанная с ними игровая логика. Интерфейсы JNI
объявлены в NativeCore, NativeCommon, FlightPhysics, NativeFlight и
client/NativeClient. Rust хранит состояние полёта по числовому
идентификатору и не сохраняет ссылки на объекты Minecraft.

Версии Minecraft, NeoForge и идентификаторы релизов Modrinth задаются
в gradle.properties. Метаданные мода находятся в
src/main/resources/META-INF/neoforge.mods.toml.
