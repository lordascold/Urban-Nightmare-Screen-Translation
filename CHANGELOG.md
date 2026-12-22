# Changelog

## 2.22.2
**EN**
- Lite mode is faster: a screen read again with the same text in the same places reuses the last answer instead of searching the strings again. Screen pixels are now read in rows instead of one by one (patches, colours, change checks); the result is exactly the same, only quicker, in both modes.
- Diagnostics show the time of each stage: capture=, ocr=, find= (string search), paint=, round=.

**RU**
- Лёгкий режим быстрее: повторно прочитанный экран с тем же текстом на тех же местах берёт прошлый ответ вместо нового поиска строк. Пиксели экрана теперь читаются строками, а не по одному (заплатки, цвета, проверка изменений) — результат тот же, только быстрее, в обоих режимах.
- В диагностике видно время каждого этапа: capture= (снимок), ocr= (распознавание), find= (поиск строк), paint= (отрисовка), round= (весь цикл).

## 2.22.1
**EN**
- The status notification also shows when the translation cannot work, with the reason and what to do: no active translation pack, Android refusing screenshots of the game (4 in a row), text recognition failing (3 in a row). When the service is turned off (by the user or the system), a notification says so instead of disappearing silently.

**RU**
- Уведомление о состоянии показывает и ошибки — с причиной и что делать: не выбран пак перевода, Android не даёт снимать экран игры (4 раза подряд), не работает распознавание текста (3 раза подряд). Если службу выключили (вы или система), уведомление сообщает об этом, а не пропадает молча.

## 2.22.0
**EN**
- A quiet notification shows whether the translation works right now: "translating" (a translation is on screen), "working" (watching the game, nothing to translate on this screen: menus, battle), "paused", "waiting" (start the game from Urban Nightmare), "the game is not on screen" or "getting ready". Its button pauses or turns the translation on, like the Quick Settings tile. On Android 13+ the app asks once for permission to show notifications; the notification can be hidden in the system's notification settings ("Translation status").

**RU**
- Тихое уведомление показывает, работает ли перевод прямо сейчас: «переводит» (перевод на экране), «работает» (следит за игрой, на этом экране переводить нечего: меню, бой), «пауза», «ожидание» (запустите игру через Urban Nightmare), «игра не на экране» или «подготовка». Кнопка в нём ставит перевод на паузу или включает его, как плитка в шторке. На Android 13+ приложение один раз спросит разрешение на уведомления; скрыть уведомление можно в настройках уведомлений системы («Состояние перевода»).

## 2.21.0
**EN**
- Lite mode for weak phones (e.g. Samsung Galaxy A05): the screen is read about every 0.7 s in a smaller picture (1280 px), without the second check frame, so the game keeps its frame rate. Turns itself on for phones with 4 GB of memory or less; a switch in Settings turns it on or off.
- Settings diagnostics show the time of the last text recognition and of the whole round (ocr= / round=), and whether Lite mode is on, to compare phones.

**RU**
- Лёгкий режим для слабых телефонов (например, Samsung Galaxy A05): экран читается примерно раз в 0,7 с в уменьшенном виде (1280 px), без второго проверочного снимка, поэтому игра не теряет кадры. Включается сам на телефонах с памятью 4 ГБ и меньше; переключатель в Настройках.
- В диагностике в Настройках видно время последнего распознавания текста и всего цикла (ocr= / round=) и включён ли лёгкий режим — чтобы сравнивать телефоны.

## 2.20.0
**EN**
- The translation is drawn in the game's own fonts: Mikodacs for names, places and titles, Pretendard for dialogue and notes (both with Cyrillic, SIL Open Font License; license texts in assets/fonts).
- Faster: the screen is read again as soon as Android allows the next screenshot (about 3 times a second instead of every 0.7–0.9 s), and a new speaker or line is read in the same round instead of the next one.
- Steadier: a line already on screen is kept exactly as drawn while the game's text under it is unchanged (no re-drawing, no twitching); names and captions survive a missed reading like dialogue; a long pause on one line no longer ends the scene.

**RU**
- Перевод рисуется шрифтами самой игры: Mikodacs для имён, мест и заголовков, Pretendard для диалогов и заметок (оба с кириллицей, лицензия SIL Open Font License; тексты лицензий в assets/fonts).
- Быстрее: экран читается снова, как только Android разрешает следующий снимок (около 3 раз в секунду вместо раза в 0,7–0,9 с), а новый говорящий или реплика читаются в том же цикле, а не в следующем.
- Стабильнее: уже показанная строка остаётся ровно такой же, пока текст игры под ней не изменился (без перерисовки и дёрганья); имена и подписи переживают пропущенное чтение, как и диалог; долгая пауза на одной реплике больше не обрывает сцену.

## 2.19.0
**EN**
- The opening lines of Canto chapters (a single line in the middle of a black screen) are translated.
- Canto 10: the Suicide Vending Machine's screen (its question in the middle of the red screen) is translated.

**RU**
- Переводятся вступительные строки глав Канто (одна строка посреди чёрного экрана).
- Канто 10: переводится экран Машины самоубийств (вопрос посреди красного экрана).

## 2.18.1
**EN**
- Update check is no longer held back for an hour: the app looks for a new release every time it is opened or returned to (at most once in 5 minutes), so a fresh release is offered right away.
- If the GitHub API refuses (it allows 60 calls an hour per address, shared by many phones on a mobile network), the app reads the release page instead. Before, such a refusal looked like "You have the latest version".
- "Check for updates" now says when the check failed and why.

**RU**
- Проверка обновлений больше не ждёт час: приложение ищет новый релиз при каждом открытии или возврате в него (не чаще раза в 5 минут), поэтому свежий релиз предлагается сразу.
- Если GitHub API отказывает (он даёт 60 запросов в час на адрес, а в мобильной сети один адрес делят многие телефоны), приложение читает страницу релиза. Раньше такой отказ выглядел как «У вас последняя версия».
- «Проверить обновления» теперь сообщает, если проверка не удалась, и почему.

## 2.18.0
**EN**
- Story lines appear during camera shakes, flashes and other scene animations: in a story scene only the dialogue box is watched for movement, so the translation no longer waits for the animation to end.

**RU**
- Реплики появляются во время тряски камеры, вспышек и других анимаций сцены: в сюжете движение отслеживается только в окне диалога, и перевод больше не ждёт окончания анимации.

## 2.17.0
**EN**
- New setting "Only when started from Urban Nightmare" (on by default): the translation works only in a game started with "Play with translation", the home-screen shortcut or the quick-settings tile. A game opened from the home screen stays in English.
- The session ends when the game is started again (its start-up warning is seen) or has been in the background for 3 minutes.
- The quick-settings tile turns the translation on for the game that is already running.

**RU**
- Новая настройка «Только при запуске через Urban Nightmare» (включена по умолчанию): перевод работает только в игре, запущенной кнопкой «Играть с переводом», ярлыком «Играть» или плиткой в шторке. Игра, открытая с рабочего стола, остаётся на английском.
- Сеанс заканчивается, когда игра запускается заново (виден её стартовый экран-предупреждение) или 3 минуты находится в фоне.
- Плитка в шторке включает перевод для уже запущенной игры.

## 2.16.1
**EN**
- The Library opens instantly: each source's catalog is kept on disk and shown right away, then refreshed in the background.
- A slow or unreachable mirror no longer leaves "Loading…" on screen forever: the first load gives up after 15 seconds.
- The "Built-in translation" switch in Settings always shows the real state: "Play with translation", the home-screen shortcut and the quick-settings tile turn translation on, and the switch now follows them.

**RU**
- Библиотека открывается сразу: каталог каждого источника сохраняется на телефоне, показывается мгновенно и обновляется в фоне.
- Медленное или недоступное зеркало больше не оставляет вечную «Загрузку…»: первая загрузка прерывается через 15 секунд.
- Переключатель «Перевод прямо в игре» в Настройках всегда показывает реальное состояние: «Играть с переводом», ярлык «Играть» и плитка в шторке включают перевод, и переключатель теперь это отражает.

## 2.16.0
**EN**
- Self-update: the app checks GitHub releases on start and when Settings is opened, downloads the new APK and opens the system installer. New "Check for updates" button in Settings.
- Steadier during animations: a new line that was not matched for certain is shown only after two readings agree, so shakes and flashes no longer swap in a wrong line. A line stays translated through brief recognition misses while the game text under it is unchanged.
- The inherited floating window and the background opacity slider are gone. The Quick Settings tile "Urban Nightmare" now pauses/resumes the in-place translation. The "Play" home-screen shortcut works again.
- Requires Android 11 or newer.

**RU**
- Автообновление: приложение проверяет релизы на GitHub при запуске и при входе в Настройки, скачивает новый APK и открывает системную установку. В Настройках появилась кнопка «Проверить обновления».
- Стабильнее на анимациях: новая реплика, найденная не наверняка, показывается только после двух совпавших чтений экрана, так что тряска и вспышки больше не подменяют перевод чужой строкой. При кратких сбоях распознавания перевод остаётся на месте, пока текст игры под ним не изменился.
- Убраны унаследованное плавающее окно и ползунок непрозрачности фона. Плитка «Urban Nightmare» в быстрых настройках ставит перевод на паузу и снимает с неё. Снова работает ярлык «Играть» на иконке.
- Нужен Android 11 или новее.

## 2.13.1
**EN** — First public release: in-place story translation (Cantos, Intervallos, Identity stories, Canto 10 RPG, Dante's Notes, story log); English reference and the active pack update themselves.

**RU** — Первый публичный релиз: перевод сюжета поверх текста игры (Канто, Интервалло, истории Личностей, РПГ Канто 10, «Заметки Данте», журнал); английский справочник и активный пак обновляются сами.
