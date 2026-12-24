# OS1: материалы для дизайна Саманты

Источник https://github.com/nickvasilescu/os1-her, commit `a3a7bc4e6cc47ef838e9314f0f62b5cc16df4df7`, сбор 2026-12-24.
Собранные файлы: [manifest](manifest.json). Компоненты источника: [source index](source-index.json).
Исходный репозиторий не запускался. Production-код и ресурсы Android не изменены. Аудио/музыка не скачивались и не воспроизводились.

## AC1: воспроизводимый источник

[MIT LICENSE](https://github.com/nickvasilescu/os1-her/blob/a3a7bc4e6cc47ef838e9314f0f62b5cc16df4df7/LICENSE): Copyright (c) 2026 Nicholas Vasilescu. При переносе существенных частей сохранить copyright и полный MIT notice.
Source index содержит Git blob SHA, SHA256, размер и permalink для 21 изученного файла. Manifest отдельно перечисляет файлы, включённые в пакет. Ссылки на код не означают, что весь исходный код импортирован.
Отдельного Figma/Paper export или URL в изученном UI tree нет; комментарий tokens.css упоминает Paper file «OS1 — Her · Claude's take».

## AC2: артефакты и экранная карта

- assets/icon.svg — 128×128, coral gradient, luminous infinity ribbon; SVG blur/filter потребует адаптации в native Canvas или статического export; это референс, не launcher-иконка Саманты.
- assets/screenshots/startup.png, home.png, inbox.png, canvas.png, memory.png — реальные desktop screenshot references. Сохранены; hashes/размеры в manifest. Все пять PNG просмотрены основным агентом. Демо-записи не переносить в пользовательские данные.
- packages/ui/src/App.tsx — source map surfaces.
- screens/Screens.tsx — Preflight, Boot01, Setup02, Waking03, Conversation04, Naming05.
- surfaces/HomeAndSwarm.tsx — Home06, Swarm11. Home: coral horizon на56% высоты, имя слева сверху, Presence340px, chips. Swarm как функция в Android не нужен.
- surfaces/InboxSurface.tsx — Inbox07/08, визуальные паттерны карточек.
- surfaces/ComputerSurfaces.tsx — YourComputer09/HerComputer10, вне scope Саманты.
- surfaces/CanvasSurface.tsx — Canvas12, возможный образец карточек результатов поиска.
- surfaces/SettingsSurfaces.tsx — Connectors13, Voice14, Memory15. Memory: header, filter pills, responsive min300px grid, cream paper cards, inline add form. Переносить стиль без неподдержанных категорий/автосохранения.
- components/Presence.tsx — Canvas2D, не PNG/Lottie. Состояния asleep/listening/thinking/speaking/working. Кольцо превращается в трёхлепестковую ленту из9 волокон, getLevel управляет амплитудой. Для Android пригоден лёгкий custom View/Canvas; состояния должны отражать фактическую работу.
- components/SayChips.tsx — доступные действия в pills. Не обеспечивает голосовую навигацию само по себе.
- components/Modals.tsx — подтверждение, UndoToastBar, remembered badge, AmbientDock.
- components/InfinityLoader.ts + screens/StartupSequence.tsx — Three.js/WebGL shader animation. Для основного телефона предпочтительна упрощённая native анимация без постоянного WebGL/звука.

Все source URLs перечислены в JSON как commit-pinned ссылки.

## AC3: фактические токены

Источник: [tokens.css](https://github.com/nickvasilescu/os1-her/blob/a3a7bc4e6cc47ef838e9314f0f62b5cc16df4df7/packages/ui/src/tokens.css).

| Токен | Значение |
| --- | --- |
| coral / deep / glow | #cd4f33 / #a84832 / #e06a4c |
| cream / studio / paper | #d4bc9a / #edd7bd / #fffdf9 |
| ink | #38281e |
| ink-dim / faint | rgba(56,40,30,0.62) / 0.16 |
| on-coral | paper; dim alpha0.66; faint alpha0.30 |
| plum / cobalt / mustard | #8a5866 / #4a78c8 / #d9a53a |
| sage / teal / crimson | #8fa88f / #3a9a96 / #a8273c |

Coral background: две radial gradient, центр свечения50%/42%, deeper edges.
Paper radius22, studio/glass radius20, pill radius999; кнопка padding9×18; память card padding18×20, gap14 list/10 card. Home gap32. Это desktop CSS px, не готовые Android dp.
Типографика: display200 72/72px, spoken200 44/58, lead300 22/32, heard300 italic18, label500 12 tracking0.18em, mono400 12 tracking0.14em.
Motion: cubic-bezier(0.22,0.61,0.36,1); fade600ms +translateY6px; surface750ms opacity/blur6; pills180ms, pressed scale0.97; dock240ms; floating -9px, base4.2s. CSS reduced-motion отключает fade/surface.

## Шрифты и кириллица

Бинарников в репозитории нет. CSS импортирует @fontsource, package-lock фиксирует5.3.0.
DM Sans: 200/300/400/500 и italic200/300; DM Mono400; Mrs Saint Delafield400 для подписи Samantha.
Все три имеют OFL-1.1. Metadata каждого пакета содержит только latin/latin-ext, без Cyrillic. Нужен единый кириллический шрифт для русского UI (например, системный Android sans-serif); иначе получится смешанный fallback. Это решение адаптации, не исходный токен.
Pinned metadata/LICENSE URLs, полная атрибуция каждого семейства: [Source index](source-index.json), раздел fonts. Локальные доказательства: каталог font-evidence с metadata.json и LICENSE каждого семейства. Font binaries не скачивались.

## AC4: ограничения Android

1. Переносить стиль в текущие Android Views, без Electron/backend/LiveKit/cloud/платных API.
2. Сохранить реальные permission/headset/busy/error guards, явное подтверждение записи, Stop и lifecycle. Минимализм не должен скрывать невозможность запуска.
3. Главный экран: coral background, имя, индикатор, основная кнопка,2–3 доступных действия. «Моя память»: одна колонка cream cards. Настройки и диагностика отдельно.
4. Desktop fixed corners/padding52–56 и размеры340–460px переложить в safe insets/портрет, проверить font scale/Android back.
5. Проверить контраст, touch targets минимум48dp, TalkBack. Исходные10–12px/low-opacity controls нельзя переносить буквально.
6. Не обещать wake word/чтение заметок/full duplex от смены дизайна. Текущее generic Saved/count сохраняет ограничения.
7. Статические ассеты сохранять с provenance/notice; процедурную анимацию переносить отдельно. Звуковую часть не собирать.

AC1–4 исследовательского сбора выполнены. Следующий шаг — принять Android screen/design specification, затем отдельным PR внедрить тему и пользовательские экраны.

## Pinned font metadata и лицензии

- @fontsource/dm-sans@5.3.0: [metadata](https://cdn.jsdelivr.net/npm/@fontsource/dm-sans@5.3.0/metadata.json), [LICENSE](https://cdn.jsdelivr.net/npm/@fontsource/dm-sans@5.3.0/LICENSE).
- @fontsource/dm-mono@5.3.0: [metadata](https://cdn.jsdelivr.net/npm/@fontsource/dm-mono@5.3.0/metadata.json), [LICENSE](https://cdn.jsdelivr.net/npm/@fontsource/dm-mono@5.3.0/LICENSE).
- @fontsource/mrs-saint-delafield@5.3.0: [metadata](https://cdn.jsdelivr.net/npm/@fontsource/mrs-saint-delafield@5.3.0/metadata.json), [LICENSE](https://cdn.jsdelivr.net/npm/@fontsource/mrs-saint-delafield@5.3.0/LICENSE).
