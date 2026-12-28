# Происхождение звуков KVN FPV

В этой версии двигатели, пролёты, взрывы, разлёт деталей и эффекты «Иглы» собраны из записей с Freesound. Авторских полевых записей конкретных игровых аппаратов нет. Голоса КВН, Swift, Mavic 3T, «Ланцета», «Булавы», Hornet и звуки «Иглы» представляют собой игровые реконструкции по аналогам. Аудио из видеорепортажей или игр в эти эффекты не добавлялось.

## Лицензированные записи

Все 29 исходников в таблице опубликованы на условиях [CC0 1.0](https://creativecommons.org/publicdomain/zero/1.0/). Время указано в секундах относительно локальных копий. Для исходников с несколькими вырезками указан охватывающий интервал. Точные границы по каждой модели и параметры обработки сохранены в `build/FieldAudio/bake.py` и `reserve.py` в архиве изменений. Вырезки сведены в моно, отфильтрованы, изменены по скорости и уровню, у петель совмещены края. Дальние варианты имеют ослабленные высокие частоты. Формат игровых файлов — Ogg Vorbis 48 кГц.

| Источник и автор | Лицензия | Интервалы, с | Использование |
|---|---|---|---|
| [Quadcopter Drone Stalking Hovering 1 — qubodup](https://freesound.org/people/qubodup/sounds/854353/) | CC0 | 0,04–6,26 | kvn_high, fpv_fly. Резерв vector_x4, p1_sun |
| [Quadcopter Drone Stalking Hovering 2 — qubodup](https://freesound.org/people/qubodup/sounds/854354/) | CC0 | 0,03–4,98 | fpv_low, fpv_high, lancet_fly. Резерв yolka |
| [Quadcopter Drone Start Launch Flying Away 1 — qubodup](https://freesound.org/people/qubodup/sounds/854355/) | CC0 | 0,006–0,66 | kvn_start, bulava_start |
| [Quadcopter Drone Start Launch Flying Away 2 — qubodup](https://freesound.org/people/qubodup/sounds/854356/) | CC0 | 0,049–0,69 | fpv_start, lancet_start, kvn_up, fpv_up |
| [Big Slow Heavy Drone Hovering Idle Loop — qubodup](https://freesound.org/people/qubodup/sounds/854382/) | CC0 | 0,05–7,05 | kvn_fly, bulava_fly. Уже обработанная запись винтов. Резерв baba_yaga |
| [FPV Drone Flight 1 — qubodup](https://freesound.org/people/qubodup/sounds/854464/) | CC0 | 0,275–0,957 | kvn_up, fpv_up. Короткий фрагмент набора оборотов |
| [UAS Drone Hover 01.wav — DCPoke](https://freesound.org/people/DCPoke/sounds/387985/) | CC0 | 7–41 | Висение Phantom. kvn и fpv (low, fly, high), lancet_fly, bulava_fly, hornet_fly, обдув, резерв |
| [Tiny Hawk 2 short flight.wav — Sadiquecat](https://freesound.org/people/Sadiquecat/sounds/677833/) | CC0 | 17–30 | fpv_high, выделена середина |
| [Dji Mavic Mini 2 descent and landing — Sadiquecat](https://freesound.org/people/Sadiquecat/sounds/683297/) | CC0 | 11,92–13,36 | Все stop, замедление винтов |
| [Dji Mavic Mini 2 hover above ground UP-DOWN XY mic placement Zoom H5.wav — Sadiquecat](https://freesound.org/people/Sadiquecat/sounds/683298/) | CC0 | 4–24,7 | mavic_fly, bulava_fly, узкие полосы для igla_search и igla_locked. Резерв supercam, bramor |
| [Dji Mavic Mini 2 propeller start-up — Sadiquecat](https://freesound.org/people/Sadiquecat/sounds/683299/) | CC0 | 0,71–15,44 | kvn_low, mavic_fly, lancet_fly, hornet_fly, mavic_start, hornet_start. Резерв darts, darts_twin и prop |
| [Drone / Multicopter Flyby Mavic 2 Pro — Lukzus](https://freesound.org/people/Lukzus/sounds/522673/) | CC0 | 2,25–2,89 и фрагменты 8,89–9,75 и 21,15–22,24 | kvn_cut, fpv_cut, flyby у kvn, mavic, bulava, hornet. У пролётов ослаблены тональные пики |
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
- Обдув идёт в `_air`, `_flyby`, `_frame`, а у КВН и Swift также в `_up`. Взрывы пяти групп `kvn`, `fpv`, `hornet`, `drop` и `air` используют окончания `_blast`, `_blast2` и `_blast3` и их копии `_far`. У КВН и Swift все шесть файлов взрыва побайтно совпадают с Hornet, включая дальние версии. Дубли 1–3 в таблице соответствуют этим окончаниям. В воздухе нет слоя осыпающегося грунта. Для разлёта деталей Hornet также созданы парные варианты `_far`.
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
