package com.drts.tv.data

data class Playlist(
    val id: Long = 0,
    val kind: String,          // "M3U" | "XTREAM"
    val name: String,
    val url: String = "",      // M3U URL
    val host: String = "",     // Xtream host, e.g. http://host:8080
    val user: String = "",
    val pass: String = "",
    val epgUrl: String = "",       // адрес EPG, который реально используется (может быть из выбранного источника)
    val updatedAt: Long = 0,
    val tag: String = "",          // метка игрока/поставщика, чтобы различать плейлисты
    val epgPlaylistUrl: String = "", // url-tvg из самого плейлиста (не перезаписывается выбранным источником)
)

data class Group(
    val id: Long,
    val playlistId: Long,
    val name: String,
    val sort: Int,
    val hidden: Boolean = false,
)

data class Channel(
    val id: Long,
    val playlistId: Long,
    val groupId: Long,
    val num: Int,
    val name: String,
    val logo: String,
    val streamUrl: String,
    val tvgId: String,
    val favorite: Boolean = false,
    val catchupMode: String = "",
    val catchupDays: Int = 0,
    val catchupSource: String = "",
    val archiveMinutes: Int = 0,
    val hidden: Boolean = false,
)

data class Program(
    val channelId: Long,
    val start: Long,
    val end: Long,
    val title: String,
    val desc: String,
)

/** Результат разбора плейлиста: группа + канал. */
data class ParsedChannel(
    val group: String,
    val num: Int,
    val name: String,
    val logo: String,
    val streamUrl: String,
    val tvgId: String = "",
    val catchupMode: String = "",
    val catchupDays: Int = 0,
    val catchupSource: String = "",
    val archiveMinutes: Int = 0,
)

data class ParsedPlaylist(
    val channels: List<ParsedChannel>,
    val epgUrl: String = "",
    val header: Map<String, String> = emptyMap(),
)
