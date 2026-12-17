package dev.aurral.android

// Playlist jobs and library entries can point at the same recording.
internal class LocalCopies(songs: List<Track>) {
    private val exact = songs.associateBy { it.key }
    private val byId = songs.filter { it.id > 0 }.associateBy { it.id }
    private val byName = songs.groupBy { musicKey(it.title) to musicKey(it.artist) }

    fun find(song: Track): Track? {
        exact[song.key]?.let { return it }
        byId[song.id]?.let { return it }
        val title = musicKey(song.title)
        val artist = musicKey(song.artist)
        if (title.isEmpty() || artist.isEmpty()) return null
        return byName[title to artist]?.singleOrNull {
            (song.id <= 0 || it.id <= 0) &&
                (song.album.isBlank() || it.album.isBlank() || musicKey(song.album) == musicKey(it.album))
        }
    }

    fun plan(rows: List<Track>): List<Track> {
        val planned = mutableMapOf<Long, Track>()
        return rows.map { song ->
            find(song) ?: if (song.id > 0) planned.getOrPut(song.id) { song } else song
        }
    }
}
