package com.maxrave.simpmusic.utils

import com.maxrave.domain.data.model.importdata.LinkImportSong
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SpotifyPlaylistImporterTest {

    @Test
    fun parsesStandardAndLocalizedSpotifyUrls() {
        val playlist = SpotifyPlaylistImporter.parseSpotifyUrl(
            "https://open.spotify.com/playlist/37i9dQZF1DXcBWIGoYBM5M?si=abcdef12345"
        )
        assertNotNull(playlist)
        assertEquals(SpotifyLinkType.PLAYLIST, playlist.type)
        assertEquals("37i9dQZF1DXcBWIGoYBM5M", playlist.id)

        val intlAlbum = SpotifyPlaylistImporter.parseSpotifyUrl(
            "https://open.spotify.com/intl-ru/album/4aawyAB9vmqN3uQ7FjRGTy?si=xyz"
        )
        assertNotNull(intlAlbum)
        assertEquals(SpotifyLinkType.ALBUM, intlAlbum.type)
        assertEquals("4aawyAB9vmqN3uQ7FjRGTy", intlAlbum.id)

        assertNull(SpotifyPlaylistImporter.parseSpotifyUrl("https://youtube.com/watch?v=dQw4w9WgXcQ"))
    }

    @Test
    fun extractsYouTubeAndYtMusicPlaylistIds() {
        assertEquals(
            "PL1234567890_abc-DEF",
            SpotifyPlaylistImporter.extractYouTubePlaylistId(
                "https://music.youtube.com/playlist?list=PL1234567890_abc-DEF&si=xyz"
            )
        )
        assertEquals(
            "RDCLAK5uy_test123",
            SpotifyPlaylistImporter.extractYouTubePlaylistId(
                "https://www.youtube.com/watch?v=abc123def45&list=RDCLAK5uy_test123"
            )
        )
        assertNull(SpotifyPlaylistImporter.extractYouTubePlaylistId("https://open.spotify.com/playlist/abc"))
    }

    @Test
    fun cleansNoisyTrackTitlesAndNonBreakingSpaces() {
        assertEquals("Starboy", SpotifyPlaylistImporter.cleanTitleForSearch("Starboy (feat. Daft Punk)"))
        assertEquals("Bohemian Rhapsody", SpotifyPlaylistImporter.cleanTitleForSearch("Bohemian Rhapsody - Remastered 2011"))
        assertEquals("Blinding Lights", SpotifyPlaylistImporter.cleanTitleForSearch("Blinding\u00A0Lights"))
    }

    @Test
    fun parsesSpotifyEmbedNextDataHtmlWithNbsp() {
        val sampleHtml = """
            <html><body>
            <script id="__NEXT_DATA__" type="application/json">
            {
              "props": {
                "pageProps": {
                  "state": {
                    "data": {
                      "entity": {
                        "name": "My\u00A0Mix",
                        "coverArt": { "sources": [{ "url": "https://img.example/cover.jpg" }] },
                        "trackList": [
                          { "uri": "spotify:track:1", "title": "Blinding Lights - Radio Edit", "subtitle": "The Weeknd", "duration": 200040, "isExplicit": false },
                          { "uri": "spotify:track:2", "title": "Starboy (feat. Daft Punk)", "subtitle": "The Weeknd,\u00A0Daft Punk", "duration": 230453, "isExplicit": true }
                        ]
                      }
                    }
                  }
                }
              }
            }
            </script>
            </body></html>
        """.trimIndent()

        val parsed = SpotifyPlaylistImporter.parseEmbedHtml(sampleHtml)
        assertNotNull(parsed)
        assertEquals("My Mix", parsed.title)
        assertEquals("https://img.example/cover.jpg", parsed.thumbnailUrl)
        assertEquals(2, parsed.tracks.size)
        assertEquals("Blinding Lights", parsed.tracks[0].title)
        assertEquals(listOf("The Weeknd"), parsed.tracks[0].artistName)
        assertEquals(200, parsed.tracks[0].durationSeconds)
        assertEquals("Starboy", parsed.tracks[1].title)
        assertEquals(listOf("The Weeknd", "Daft Punk"), parsed.tracks[1].artistName)
        assertTrue(parsed.tracks[1].isExplicit)
    }

    @Test
    fun buildsValidLinkImportJsonForMergedPlaylists() {
        val p1 = FetchedSpotifyPlaylist(
            title = "Spotify Mix",
            thumbnailUrl = "https://img.example/1.jpg",
            tracks = listOf(
                LinkImportSong(key = "k1", title = "Song A", artistName = listOf("Artist 1"), durationSeconds = 180),
                LinkImportSong(key = "k2", title = "Song B", artistName = listOf("Artist 2"), durationSeconds = 210),
            )
        )
        val json = SpotifyPlaylistImporter.buildLinkImportJson(listOf(p1))
        assertTrue(json.contains("\"key\":\"k1\""))
        assertTrue(json.contains("\"keys\":[\"k1\",\"k2\"]"))
        assertTrue(json.contains("\"title\":\"Spotify Mix\""))
    }
}
