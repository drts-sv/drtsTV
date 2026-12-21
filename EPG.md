# Источники телепрограммы (EPG)

Проверка 21.12.2026, МСК. Все адреса — XMLTV (XML или gzip). «Покрытие» — число каналов плейлиста провайдера
(2587 каналов, из них «Общие» 15, «Новости» 8, «Кино» 90, «Детские» 54, «новые каналы» 2331), у которых нашлась
передача в момент проверки (сопоставление как в приложении: `tvg-id` → точное имя → имя без качества).

## Рабочие (файл обновляется в тот же день)

| # | Источник | URL | Размер | Last-Modified (21.12) | Каналов / передач | Покрытие pl1 | Описания | Горизонт |
|---|----------|-----|--------|------------------------|-------------------|--------------|----------|----------|
| 1 | **iptvx.one (как в TiviMate)** | `https://iptvx.one/EPG` → 302 `https://doas.top/epg.xml.gz` | 23,6 МБ | 16:21 GMT | 4456 / 289 709 | 1188 (Общие 15/15) | есть | до 26.12 |
| 2 | gabbarit · epg_lite | `http://gabbarit.drm-play.com/epg_lite.xml.gz` | 19,9 МБ | 17:05 GMT | 4224 / 859 595 | **1315** («новые каналы» 1077) | нет | до 10.01 |
| 3 | gabbarit · epg_1 | `http://gabbarit.drm-play.com/epg_1.xml.gz` | 113,9 МБ | 17:05 GMT | 4224 / 859 595 | 1315 | есть | до 10.01 |
| 4 | lightiptv / filmax (один файл) | `http://epg.lightiptv.cc/epg.xml.gz`, `https://filmax-tv.ru/epg.xml.gz` | 28,9 МБ | 18:01 GMT | 1749 / 396 765 | 473 | есть | — |
| 5 | teleguide.info | `https://teleguide.info/download/new3/xmltv.xml.gz` → `https://81.p.giex.ru/...` | 4,4 МБ | — | 676 / 158 509 | 317 | есть | до 28.12 |
| 6 | programtv.ru | `http://programtv.ru/xmltv.xml.gz` | 0,9 МБ | 03:26 GMT | 536 / 59 518 | 318 | есть | до 24.12 (Первый канал отсутствует) |

Доп. варианты iptvx.one: `https://iptvx.one/epg/epg_lite.xml.gz` и `https://iptvx.one/epg/epg.xml.gz` — оба
дают один и тот же файл (24 057 747 Б, md5 `23ddf0f85cafb64ecbb07c33ad6e70a2`, 4474 канала, 292 637 передач,
17:38 GMT).

**Вывод:** основной — `iptvx.one/EPG` (быстро, свежий, с описаниями, покрывает все федеральные + Москва 24 +
Русский детектив). Запасной с максимальным покрытием — `gabbarit · epg_lite` (больше «новых каналов»,
но без описаний). `gabbarit · epg_1` — то же с описаниями, но 114 МБ (долго качать).

## Застывшие / нерабочие (на 21.12.2026)

| Источник | URL | Состояние |
|----------|-----|-----------|
| epg.one (все варианты) | `http://epg.one/epg2.xml.gz`, `epg.xml.gz`, `epg.xml`, `epg2.xml`, `pp.xml.gz` | не перегенерируется с 20.12 21:38 GMT; у части каналов программы кончаются 21.12 |
| cdn.epg.one (url-tvg плейлиста) | `http://cdn.epg.one/epg.xml.gz` | файл свежий (41 967 006 Б, 21.12 12:42 GMT), но с этой сети скачивание обрывается на ~34 КБ |
| Ilook / Edem | `http://epg.it999.ru/epg.xml.gz`, `edem.xml.gz` | файл от 20.12 21:38 GMT (то же, что epg.one); ключевые каналы не находятся |
| epg.do.am | `http://epg.do.am/tv.gz` | 404 |
| epg.iptvx.tv | `http://epg.iptvx.tv/xmltv.xml.gz` | нет ответа |
| epg.roshen.live | `http://epg.roshen.live/tvguide.xml` | ~1 КБ/с |
| kineskop | `http://st.kineskop.tv/epg.xml.gz` | 404 |
| topiptv.info | `http://topiptv.info/download/topiptv.xml.gz` | таймаут |
| greatiptv / klimedia / shara-tv / iptv-content | `https://epg.greatiptv.cc/iptv.xml.gz`, `https://klimedia.space/epg.xml.gz`, `http://stb.shara-tv.org/epg/epgtv.xml.gz`, `http://iptv-content.webhop.net/guide.xml` | нет ответа |
| epgx.net | `https://epgx.net/epg.xml.gz` | 22,9 МБ, ~0,4 КБ/с — непригодно |
| epg.iptvx.tv / epg.do.am и пр. из старых списков | — | проверены выше |

## Соответствие в приложении

Список — `EPG_SOURCES` в `app/src/main/java/com/drts/tv/AppModel.kt`; выбор: Настройки → «Плейлист и EPG» →
«Источник телепрограммы». Источник по умолчанию — `iptvx.one · EPG`. Ручной ввод адреса — «свой источник».
