# Происхождение звуков KVN FPV

Звуки аппаратов в игре представляют собой реконструкции по аналогам. Взрывы смонтированы из записей Freesound, звуковой дорожки видео Sounds of Changes и трёх роликов, предоставленных автором сборки. Модель аппарата на каждой записи не установлена.

## Обработка моторов в scripts/drone_motors.py

Файлы `_low`, `_fly`, `_high`, `_fly_far`, `_air`, `_start`, `_stop`, `_flyby`, `_up`, `_cut` с префиксами `kvn`, `fpv`, `mavic`, `lancet`, `bulava`, `hornet` и файлы `geran_4_fly`, `geran_4_frame`, `geran_4_fly_far` пересобраны из своих же прежних версий. Исходники, авторы и лицензии в таблицах ниже остаются в силе. Изменения: тоны моторов отделены от шума и перестроены по высоте, добавлен уход оборотов, шум воздуха промодулирован частотой лопастей, изменены эквализация и уровень. Средние петли КВН и Swift сведены из прежних малой и высокой.

Добавлены слои из новых записей. Использованы MP3-превью HQ с Freesound, время указано в секундах относительно них.

| Запись и автор | Лицензия на странице | Использование |
|---|---|---|
| [FPV Drone Flight 1](https://freesound.org/people/qubodup/sounds/854464/), [FPV Drone Flight 2](https://freesound.org/people/qubodup/sounds/854465/) — qubodup | CC0 | Петли `kvn_low`, `kvn_fly`, `kvn_high`, `kvn_fly_far`, из них пуск и остановка |
| [FPV Drone Flight 3](https://freesound.org/people/qubodup/sounds/854466/) — qubodup | CC0 | Петли `fpv_low`, `fpv_fly`, `fpv_high`, `fpv_fly_far`, из них пуск и остановка |
| [UAS Drone Flying 01.wav](https://freesound.org/people/DCPoke/sounds/387984/) — DCPoke | CC0 | 12,15–13,5 с, `kvn_flyby`, `fpv_flyby`, `mavic_flyby` |
| [Jet Turbine Noise.flac](https://freesound.org/people/qubodup/sounds/205581/) — qubodup | CC0 | 14–26,5 с, `geran_4_fly`, `geran_4_frame`, `geran_4_fly_far` |

Полёты FPV автор взял из видео Fort Benning «Maneuver Battle Lab Quarterly Drone Race» (Brandon Dorrill). В описании на странице есть и отсылка к CC BY, поэтому автор и источник указаны. Запись турбины взята из видео ведомства США.

## Взрывы БПЛА в протоколе 30

Для 33 дублей с суффиксом `_close` использованы перечисленные ниже исходные миксы. Скрипт `scripts/close_blasts.py` усиливает полосу 36–135 Гц, добавляет короткие отражения нижних частот и выравнивает динамику с мягким ограничением пиков. Исходные атрибуции сохраняются.

В этой версии для КВН и всех четырёх групп Swift основой каждого из трёх дублей служит один из присланных видеороликов. Указано время в декодированном звуке. Для воспроизведения монтажа задайте `FPV_VIDEO_DIR` с исходными файлами и запустите `scripts/mix_blasts.py` вместе с остальными записями из таблицы. В сборку вошли обработанные звуковые фрагменты. Сами ролики и музыкальная заставка исключены. Сведения о лицензии роликов не предоставлены.

| Файл | Интервал, с | Применение |
|---|---|---|
| `7615550945006587158@uasaverbot.mp4` | 15,839–16,500 | Короткий резкий удар |
| `Download (3).mp4` | 3,231–4,290 | Низкий удар с отражением |
| `Download (2).mp4` | 26,913–30,520 | Раскат и короткая атака |
| `Download (2).mp4` | 25,810–26,880 и 11,140–12,320 | Подхват и сброс оборотов КВН и Swift, события `_up` и `_cut` |

В `assets/kvn/sounds/flight` находятся 11 профилей. У каждого по три дубля и две дистанции. В таблице ниже «все профили» означает `kvn`, `fpv`, `fpv_vl`, `fpv_ofsp`, `fpv_tbg`, `vog`, `vog17`, `mavic_ofsp`, `lancet`, `hornet`, `bulava`. К префиксу добавляется `_blast`, затем номер 2 или 3 со второго дубля, для дальнего варианта ещё `_far`, затем `.ogg`. Слои поверхности и отражений имеют три дубля без дальнего варианта.

Монтаж выполнен в `scripts/mix_blasts.py`. Оригиналы сведены в моно, обрезаны, выровнены по началу удара, отфильтрованы, изменены по скорости, огибающей и уровню, смешаны и перекодированы в Ogg Vorbis 48 кГц. Для Freesound использованы доступные MP3-превью HQ. Время указано в секундах относительно этих копий и исходной дорожки WebM.

| Автор и материал | Лицензия | Фрагмент и применение |
|---|---|---|
| Sounds of Changes, [The Velenje Coal Mine, Blasting, an explosion sound](https://commons.wikimedia.org/wiki/File:The_Velenje_Coal_Mine,_Blasting,_an_explosion_sound.webm) | [CC BY 3.0](https://creativecommons.org/licenses/by/3.0/) | 2,961–3,250. Отфильтрованная короткая атака из оригинального видео во всех профилях |
| KVV_Audio, [EXPLReal_Air Explosion Medium Distance 04_KVV AUDIO_FREE](https://freesound.org/people/KVV_Audio/sounds/883653/) | [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/) | 0,091–0,655. Отклик воздуха во всех профилях, поздний повтор исключён |
| julujanus, [2024-11-16 0750 field recording czestochowa zawodzie power plant chimney detonation explosion zoom h4npro](https://freesound.org/people/julujanus/sounds/768370/) | [CC0](https://creativecommons.org/publicdomain/zero/1.0/) | 5,188–7,900. Основа нижней середины во всех профилях, без обрушения |
| felix.blume, [Dynamite explosion in the mountain](https://freesound.org/people/felix.blume/sounds/251401/) | CC0 | 0,057–5,450. Естественное затухание во всех профилях, отдельная вырезка для `blast_echo` |
| Evan Cruder, [120527 05 Dynamite 1.WAV](https://freesound.org/people/Evan%20Cruder/sounds/160797/) | CC0 | 0–2,930. Один из ударов каждого профиля и дополнительная середина КВН, ВОГ-17 и Swift VL |
| Rudmer_Rotteveel, Sharp Explosion [1](https://freesound.org/people/Rudmer_Rotteveel/sounds/336006/), [2](https://freesound.org/people/Rudmer_Rotteveel/sounds/336005/), [4](https://freesound.org/people/Rudmer_Rotteveel/sounds/336011/) | CC0 | 0–0,290. Три ближние атаки всех профилей |
| unfa, [Outdoor Distant Explosion](https://freesound.org/people/unfa/sounds/613669/) | CC0 | 2,950–5,600. Все дальние дубли |
| Sheyvan, [Gravel Stone Dirt Debris Falling Small 1 10](https://freesound.org/people/Sheyvan/sounds/569743/) | CC0 | Отдельные фрагменты 0,140–3,360. `blast_soil` и `blast_stone` |
| Doshke, [Hard Plastic Crack](https://freesound.org/people/Doshke/sounds/825839/) | CC0 | 0,232–0,397. Ближний хруст рам КВН, Swift и крыльев |
| Bexhillcollege, [Thrown Object](https://freesound.org/people/Bexhillcollege/sounds/272065/) | CC0 | 0,030–0,810. Короткая вибрация `blast_metal` |

Только для сравнения прослушаны [KVV_Audio](https://freesound.org/people/KVV_Audio/sounds/788692/) и [EveningKyiv](https://freesound.org/people/EveningKyiv/sounds/752681/) под [CC BY-NC 4.0](https://creativecommons.org/licenses/by-nc/4.0/). Фрагменты этих двух записей в файлах мода и мастерах отсутствуют.

## Исходные звуки полёта, техники, «Иглы» и предыдущего монтажа

Следующая таблица документирует и прошлую версию. Для взрывов аппаратов в текущей сборке применяется таблица протокола 30.

## Лицензированные записи

Все 29 исходников в таблице опубликованы на условиях [CC0 1.0](https://creativecommons.org/publicdomain/zero/1.0/). Время указано в секундах относительно локальных копий. Для исходников с несколькими вырезками указан охватывающий интервал. Точные границы по каждой модели и параметры обработки сохранены в `build/FieldAudio/bake.py` и `reserve.py` в архиве изменений. Вырезки сведены в моно, отфильтрованы, изменены по скорости и уровню, у петель совмещены края. Дальние варианты имеют ослабленные высокие частоты. Формат игровых файлов — Ogg Vorbis 48 кГц.

| Источник и автор | Лицензия | Интервалы, с | Использование |
|---|---|---|---|
| [Quadcopter Drone Stalking Hovering 1 — qubodup](https://freesound.org/people/qubodup/sounds/854353/) | CC0 | 0,04–6,26 | kvn_high, fpv_fly. Резерв vector_x4, p1_sun |
| [Quadcopter Drone Stalking Hovering 2 — qubodup](https://freesound.org/people/qubodup/sounds/854354/) | CC0 | 0,03–4,98 | fpv_low, fpv_high, lancet_fly. Резерв yolka |
| [Quadcopter Drone Start Launch Flying Away 1 — qubodup](https://freesound.org/people/qubodup/sounds/854355/) | CC0 | 0,006–0,66 | kvn_start, bulava_start |
| [Quadcopter Drone Start Launch Flying Away 2 — qubodup](https://freesound.org/people/qubodup/sounds/854356/) | CC0 | 0,049–0,69 | fpv_start, lancet_start |
| [Big Slow Heavy Drone Hovering Idle Loop — qubodup](https://freesound.org/people/qubodup/sounds/854382/) | CC0 | 0,05–7,05 | kvn_fly, bulava_fly. Уже обработанная запись винтов. Резерв baba_yaga |
| [FPV Drone Flight 1 — qubodup](https://freesound.org/people/qubodup/sounds/854464/) | CC0 | 0,275–0,957 | Прежний вариант kvn_up и fpv_up |
| [UAS Drone Hover 01.wav — DCPoke](https://freesound.org/people/DCPoke/sounds/387985/) | CC0 | 7–41 | Висение Phantom. kvn и fpv (low, fly, high), lancet_fly, bulava_fly, hornet_fly, обдув, резерв |
| [Tiny Hawk 2 short flight.wav — Sadiquecat](https://freesound.org/people/Sadiquecat/sounds/677833/) | CC0 | 17–30 | fpv_high, выделена середина |
| [Dji Mavic Mini 2 descent and landing — Sadiquecat](https://freesound.org/people/Sadiquecat/sounds/683297/) | CC0 | 11,92–13,36 | Все stop, замедление винтов |
| [Dji Mavic Mini 2 hover above ground UP-DOWN XY mic placement Zoom H5.wav — Sadiquecat](https://freesound.org/people/Sadiquecat/sounds/683298/) | CC0 | 4–24,7 | mavic_fly, bulava_fly, узкие полосы для igla_search и igla_locked. Резерв supercam, bramor |
| [Dji Mavic Mini 2 propeller start-up — Sadiquecat](https://freesound.org/people/Sadiquecat/sounds/683299/) | CC0 | 0,71–15,44 | kvn_low, mavic_fly, lancet_fly, hornet_fly, mavic_start, hornet_start. Резерв darts, darts_twin и prop |
| [Drone / Multicopter Flyby Mavic 2 Pro — Lukzus](https://freesound.org/people/Lukzus/sounds/522673/) | CC0 | 2,25–2,89 и фрагменты 8,89–9,75 и 21,15–22,24 | Прежние kvn_cut, fpv_cut и текущие flyby у kvn, mavic, bulava, hornet. У пролётов ослаблены тональные пики |
| [Quadcopter Flyby (Multiple) — 5deMayo](https://freesound.org/people/5deMayo/sounds/524331/) | CC0 | 0,72–1,4 и 9,26–9,94 | fpv_flyby, lancet_flyby, hornet_pass. Выделен шум потока |
| [Prop Plane — Mozfoo](https://freesound.org/people/Mozfoo/sounds/440163/) | CC0 | 17–37, в резерве до 65 | Нижняя полоса hornet_fly. Резерв geran_2, fp1, liutyi |
| [rc plane fly-by 2.wav — rcEyeSoar](https://freesound.org/people/rcEyeSoar/sounds/176973/) | CC0 | 3,6–5,7 | Только резерв geran_2, добавка к piston |
| [WIND Wind through Wheatfield — Uganda](https://freesound.org/people/Uganda/sounds/38976/) | CC0 | 15,4–33,74 | Низкая полоса обдува, в том числе в резерве |
| [G09-19-Jet Engine Starts and Stops — craigsmith](https://freesound.org/people/craigsmith/sounds/437911/) | CC0 | 54–72,84, в резерве с 22 | Шум обдува, igla_motor. Резерв geran_4, geran_5, flamingo |
| [Rocket Launch.flac — qubodup](https://freesound.org/people/qubodup/sounds/182794/) | CC0 | 1,035–4,4 и 19,215–20,53 | igla_fire, igla_motor, igla_pass. В резерве flamingo также 1,53–4,52 и 7,24–10,55 |
| [Explosive.flac — qubodup](https://freesound.org/people/qubodup/sounds/189778/) | CC0 | 0,048–1,96 и 4,115–7,8 | Взрывы hornet 3, drop 2, air 1 и 2 |
| [Windy Explosion.flac — qubodup](https://freesound.org/people/qubodup/sounds/182797/) | CC0 | 0,515–4,64 | Взрыв hornet 2 |
| [Distant Explosion of Propelled Grenade — qubodup](https://freesound.org/people/qubodup/sounds/162363/) | CC0 | 0,001–0,6 | Приглушённый раскат всех дальних взрывов |
| [Fast Collision Reverb — qubodup](https://freesound.org/people/qubodup/sounds/332057/) | CC0 | 0–1,1 | hornet_break. Сохранены прежние airframe_hit и airframe_hit_far, их исходные границы не задокументированы |
| [Explosion with debris - authentic. 4kg TNT — sidohzen](https://freesound.org/people/sidohzen/sounds/165808/) | CC0 | 2,14–6,8 | Взрыв hornet 1 и тихие отражения всех взрывов |
| [2024-11-16 0750 — Czestochowa power plant chimney demolition — julujanus](https://freesound.org/people/julujanus/sounds/768370/) | CC0 | 5,13–7,78 | Взрыв drop 3 и нижняя полоса всех взрывов |
| [Real explosion recording (new year's eve, no effects) — modusmogulus](https://freesound.org/people/modusmogulus/sounds/784163/) | CC0 | 0–1,98 | Взрывы drop 1, air 3 |
| [briefcase latch open close click — rsellick](https://freesound.org/people/rsellick/sounds/545521/) | CC0 | 4–4,44 и 6,225–6,61 | start у крыльев, igla_latch, igla_fire. В резерве фрагменты 4,02–6,86 для люка, сброса и запуска |
| [Metal Latch — mm4wood](https://freesound.org/people/mm4wood/sounds/760626/) | CC0 | 30,34–33,78 | start у крыльев, igla_cover, igla_insert. Резерв hatch_open |
| [Scrap metal dropping / crashing — SamsterBirdies](https://freesound.org/people/SamsterBirdies/sounds/587443/) | CC0 | фрагменты 0,033–15,62 | hornet_break, hornet_panel, hornet_panel2, hornet_chip, hornet_chip2, hornet_chip3, igla_insert |
| [Gravel Stone Dirt Debris Falling Small 1 2 — Sheyvan](https://freesound.org/people/Sheyvan/sounds/569735/) | CC0 | фрагменты 0,18–4,84 | Все наземные взрывы, hornet_break, обе panel и три chip |

## Имена файлов и обработка

- В каталоге `assets/kvn/sounds/flight` добавьте к имени из таблицы расширение `.ogg`. Для шести префиксов `kvn`, `fpv`, `mavic`, `lancet`, `bulava`, `hornet` у каждого `_start`, `_fly` и `_stop` есть парная версия с суффиксом `_far`. К каждому `_stop`, кроме Mavic, подмешан замедляющийся основной мотор. В `_frame` смешаны фильтрованный мотор и обдув. Эти файлы оставлены для совместимости, мод больше их не воспроизводит.
- Обдув идёт в `_air`, `_flyby`, `_frame`, а у КВН и Swift также в `_up`. Прежние профили `air` и `drop` сохранены для «Иглы». Для разлёта деталей Hornet также созданы парные варианты `_far`.
- Файлы `igla_*.ogg` лежат в `assets/kvn/sounds`. Для сигналов интерфейса из записи висения выделены две узкие частотные полосы. У поиска громкость пульсирует. Отдельный игровой маячок `flight/locator.ogg` и `flight/locator_far.ogg` сохранили прежний синтезированный тройной сигнал. В 114 заменённых звуках и 82 резервных нет слоёв из генератора звуков предыдущего комплекта.
- Резерв находится в `reserve/<модель>/<модель>_<слой>.ogg`. Из основного `fly` получены пуск и остановка. Подробный список имён есть в `ingame.csv` и `reserve.csv` комплекта мастеров. Студийный пример KVN-Field использует декодированные игровые Ogg, KVN-Client и KVN-Flyby записаны на выходе звукового движка игры.

## Источники для сверки


Проверить синхронность видео с исходным звуком и достоверно выделить конкретный аппарат из доступных страниц не удалось. Для видео нет подтверждённых таймкодов, ракурсов или оценок помех. Дорожки не извлекались и в мод не включены.

| Аппарат | Проверенные ссылки и ограничения |
|---|---|
| «Ланцет» | [РИА](https://t.me/rian_ru/134559), [описание N+1](https://nplus1.ru/news/2021/12/13/seatest). Съёмка с катера, есть другой аппарат ZALA. Изолированное звучание не подтверждено. |
| «Булава» | [Первый репортаж](https://www.youtube.com/watch?v=qhYPtmosNyk), [второй материал](https://www.youtube.com/watch?v=y39lIxjSxNA), [дополнительно DEVIRO](https://www.youtube.com/watch?v=F4kNDFF1BWU). Для реконструкции использована трёхлопастная модель Bulava-Mesh. |
| Hornet | [Репортаж](https://www.youtube.com/watch?v=6AGki4QHO0g), [дополнительная запись](https://www.youtube.com/watch?v=jXvYMUO8pNk). В проекте выбрана модель Hornet-Silver-Starlink с хвостовым винтом. |
| «Игла» | На [странице Министерства обороны Азербайджана](https://mod.gov.az/en/news/air-defense-units-held-live-fire-tactical-exercise-video-51503.html) указана «Игла-С». Динамика в игре привязана к существующей анимации. |

## Моторы «Герани» в игре

Обе расцветки «Герани-2» используют один комплект. «Герань-4» имеет отдельный реактивный звук. Это игровые миксы из натурных записей. Определить точную модификацию аппарата по полевой записи нельзя.

| Запись и автор | Лицензия | Использование |
|---|---|---|
| [winter KYIV NIGHT, ANTI SHAHED AIR DEFENSE, DIST — joanasjoan](https://freesound.org/people/joanasjoan/sounds/785113/) | [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/) | 180–188,8 с, дальний гул geran_2 |
| [2 radio control planes taking off — rcEyeSoar](https://freesound.org/people/rcEyeSoar/sounds/176969/) | CC0 | 8,15–12,2 с, винтовой мотор geran_2 |
| [rc plane fly-by — rcEyeSoar](https://freesound.org/people/rcEyeSoar/sounds/176972/) | CC0 | 13–20 с, обдув geran_2 |

Таблица выше относится к прежней версии. Предыдущий звук мотора «Герани-4» из `7705851188989660448@uasaverbot.mp4` также заменён, из этого ролика взят только свист пролёта. В текущих комплектах используются только фрагменты видео, предоставленных автором мода. Права на распространение записей не проверены. У каждой модели по десять дорожек, включая раздельные записи пикирования. У «Герани-4» есть одиннадцатая, свист пролёта. Формат Ogg Vorbis, моно, 48 кГц.

### «Герань-2», белая и чёрная

Команда сборки `python scripts/geran_audio.py --prop-videos <папка_с_видео> [ffmpeg]`.

- `7613865381895228680@uasaverbot.mp4` — 1,61–4,12 и 3,72–6,95 с, обдув, пикирование и проход над слушателем.
- `7564121377893043476@uasaverbot.mp4` — 41,32–51,74 с, дальний гул.
- `7639748981895384341@uasaverbot.mp4` — больше не используется. Набор оборотов из него звучал как сирена. Новый пуск `geran_2_start` собирает `java scripts/GeranStart.java src/main/resources/assets/kvn/sounds/flight [ffmpeg]` из готовых дорожек `geran_2_frame`, `geran_2_fly_far` и `geran_2_air`.
- `7678831863980461332@uasaverbot.mp4` — 0,11–6,92 с, средний план.
- `7652777154819689749@uasaverbot.mp4` — 0,36–5,60 с, ближний звук винта и верхние гармоники для пикирования.

Дорожки `geran_2_fly`, `geran_2_frame`, `geran_2_fly_far` и `geran_2_stop` после этого обрабатывает `python scripts/geran_engine.py <папка_с_дорожками_после_--prop-videos> [папка_вывода] [ffmpeg]`. Исходные дорожки лежат в коммите 3772a38. Мотор взят из записей, искусственная октава ниже винта убрана, треск микрофона сглажен, добавлен слабый шум потока. Повторно подавать готовые дорожки на вход нельзя. После обработки пуск собирается заново через `GeranStart.java`.

### «Герань-4»

Команда сборки `python scripts/geran_audio.py --jet-videos <папка_с_видео> [ffmpeg]`.

- `7663539461355048213@uasaverbot.mp4` — 5,28–7,76 с, только верхние частоты обдува.
- `7624083909206084884@uasaverbot.mp4` — 0,14–9,59 с, гул на разных дистанциях и затухание свиста.
- `7674589902012517648@uasaverbot.mp4` — 0,83–2,36 с, гул на среднем и дальнем плане.
- `Download (5).mp4` — 1,09–2,34 и 4,53–8,39 с, ближний пролёт и гул. Из отрезка 4,78–8,32 с выделен свист для отдельного слоя пикирования.
- `Download (4).mp4` — 8,85–11,52 и 12,34–13,99 с, рычание при близком пролёте. Фрагменты сведены отдельно от звука запуска и свиста при пикировании.

### Свист пролёта «Герани-4»

Команда сборки `java scripts/GeranWhistle.java <7705851188989660448@uasaverbot.mp4> src/main/resources/assets/kvn/sounds/flight/geran_4_whistle.ogg [ffmpeg]`.

- `7705851188989660448@uasaverbot.mp4` — 3,35–9,75 с. Падающий тон примерно от 4,9 до 2,9 кГц прослежен по спектру, отделён от гула мотора и опущен на октаву, шум воздуха убран. Права на распространение записи не проверены.

### Ускоритель и пуск «Герани»

Команда сборки `python scripts/geran_launch.py [папка flight] [ffmpeg]`.

- `geran_booster`, `geran_booster_far` — хлопок зажигания из `igla_fire.ogg` и рёв из `igla_motor.ogg`. Их исходные записи [Rocket Launch.flac — qubodup](https://freesound.org/people/qubodup/sounds/182794/), [G09-19-Jet Engine Starts and Stops — craigsmith](https://freesound.org/people/craigsmith/sounds/437911/) и [briefcase latch — rsellick](https://freesound.org/people/rsellick/sounds/545521/) опубликованы на условиях CC0. Низкий гул, шипение, хлопок отделения и эхо рассчитаны в скрипте. Прежняя вырезка из `Download (4).mp4` больше не используется.
- `geran_4_start`, `geran_4_start_far` — раскрутка и розжиг двигателя из готовой дорожки `geran_4_fly`. Свист турбины, хлопок розжига и эхо рассчитаны в скрипте.
