# Changelog

## 3.0.0-test3
**EN**
- Identity skill, coin and passive descriptions are translated reliably: the Identity (or E.G.O) on screen is recognised by its title, and its own skills and passives are matched first, so OCR slips in common words ("Charge", "Count", "Skill") no longer lose the line among thousands of similar ones.
- A passive with two paragraphs is translated as one text.
- The Identity screen is now recognised at max level too (MAX / IV / MAX instead of Level Up / Uptie) and when OCR misreads the tabs ("Skil", "E.G.0"): skill names and descriptions there were left in English.
- Descriptions are drawn in the game's colours: timing tags ([On Hit], [On Use], [Combat Start]…) and status names take the colour of the English words they replace, status names are underlined, the rest keeps the game's text colour.
- Status names get their icon in front, copied from the game's own text.
- When the skill tab changes or the text scrolls, the old description is taken down at once: no more doubled or overlapping lines.
- "Sanity Cost" next to its number and "E.G.O" in capitals are translated.

**RU**
- Описания скиллов, монет и пассивок Идентичностей переводятся надёжно: Идентичность (или Э.Г.О) на экране узнаётся по титулу, и сначала сверяются её собственные скиллы и пассивки, поэтому ошибки OCR в частых словах («Charge», «Count», «Skill») больше не теряют строку среди тысяч похожих.
- Пассивка из двух абзацев переводится одним текстом.
- Экран Идентичности распознаётся и на максимальном уровне (MAX / IV / MAX вместо Level Up / Uptie), и когда OCR ошибается во вкладках («Skil», «E.G.0»): там названия и описания скиллов оставались на английском.
- Описания рисуются цветами игры: метки ([При ударе], [При использовании], [Начало боя]…) и названия статусов берут цвет заменяемых английских слов, статусы подчёркнуты, остальной текст — цветом игры.
- Перед названием статуса стоит его иконка, скопированная из текста игры.
- При смене вкладки скилла или прокрутке старое описание сразу снимается: без двойных и наложенных строк.
- Переводятся «Sanity Cost» рядом с числом и «E.G.O» заглавными.

## 3.0.0-test2
**EN**
Fixes after the first phone test:
- The Identity screen is recognised reliably (OCR often joined the tabs into one line, and the screen stayed English).
- Lines with keyword icons are translated whole ("[On Hit] Inflict 2 Attack Power Down"), not just the keyword.
- Labels keep the game's size; longer Russian takes free room first and then shrinks to fit. Titles no longer cover the E.G.O icon or run off the screen; the identity title is not cut after "ЭГО «LCE»::".
- Skill, coin and passive text is drawn in one readable colour and may use the panel's full width.
- Less flicker: a label survives a frame the OCR missed.

**RU**
Исправления после первой проверки на телефоне:
- Экран Идентичности распознаётся надёжно (OCR часто склеивал вкладки в одну строку, и экран оставался английским).
- Строки с иконками ключевых слов переводятся целиком («[При ударе] Наносит 2 …»), а не одно слово.
- Надписи — в размер игры; длинный русский сначала занимает свободное место, потом уменьшается. Титулы не закрывают значок Э.Г.О и не уходят за экран; титул Идентичности не обрезается после «ЭГО «LCE»::».
- Текст навыков, монет и пассивок — одним читаемым цветом, может занимать всю ширину панели.
- Меньше мигания: надпись переживает кадр, который OCR пропустил.

## 3.0.0-test1
**EN**
TEST BUILD (separate from the stable 2.x line). Besides the story, translates the Identity and E.G.O screens:
- Identity title, E.G.O names, skill names and descriptions (skill text and every coin), passives (Identity and E.G.O), status effect pop-ups (e.g. Charge).
- Buttons and tabs: Level Up, Uptie, Summary, Skill, E.G.O, Sanity, Passives, Skill 1-3, Defense, Awakening, Corrosion, Sanity Cost, Threadspin, Status, Resistances, Atk Weight, resistances (Ineff./Normal/Fatal).
- The Sanity tab: panic type and effect, factors increasing Sanity (numbers filled in).
- Only on these screens (they are recognised by their tabs); other menus and battle stay as they are. The sinner's name behind the title is left alone.
- Keywords are shown with the pack's own inflected forms ("Заряда").

**RU**
ТЕСТОВАЯ СБОРКА (отдельно от стабильной линии 2.x). Кроме сюжета переводит экраны Идентичности и Э.Г.О:
- титул Идентичности, названия Э.Г.О, названия и описания скиллов (текст навыка и каждой монеты), пассивки (Идентичности и Э.Г.О), окна статус-эффектов (например, Заряд).
- кнопки и вкладки: Level Up, Uptie, Summary, Skill, E.G.O, Sanity, Passives, Skill 1–3, Defense, Awakening, Corrosion, Sanity Cost, Threadspin, Status, Resistances, Atk Weight, сопротивления (Ineff./Normal/Fatal).
- вкладку Sanity: тип и эффект паники, факторы роста Силы духа (с подставленными числами).
- Только на этих экранах (узнаются по вкладкам); остальные меню и бой не трогаются. Имя грешника за титулом не переводится.
- Ключевые слова — в падежах из пака («Заряда»).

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
