package com.mizz.player.audio.explore

import com.mizz.player.library.model.TrackSourceType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExploreParsersAndMatcherTest {

    private val ytmClient = YouTubeMusicExploreClient()
    private val spotifyClient = SpotifyExploreClient()

    @Test
    fun ytmExploreHomeParser_extractsRankedSongsPlaylistsAndAlbums() {
        val chartsJson = """
        {
          "contents": {
            "singleColumnBrowseResultsRenderer": {
              "tabs": [{
                "tabRenderer": {
                  "content": {
                    "sectionListRenderer": {
                      "contents": [{
                        "musicCarouselShelfRenderer": {
                          "header": {
                            "musicCarouselShelfBasicHeaderRenderer": {
                              "title": { "runs": [{ "text": "Top songs" }] }
                            }
                          },
                          "contents": [{
                            "musicResponsiveListItemRenderer": {
                              "customIndexColumn": {
                                "musicCustomIndexColumnRenderer": {
                                  "text": { "runs": [{ "text": "1" }] }
                                }
                              },
                              "playlistItemData": { "videoId": "dQw4w9WgXcQ" },
                              "thumbnail": {
                                "musicThumbnailRenderer": {
                                  "thumbnail": {
                                    "thumbnails": [{ "url": "https://lh3.googleusercontent.com/abc=w60-h60-l90-rj" }]
                                  }
                                }
                              },
                              "flexColumns": [
                                {
                                  "musicResponsiveListItemFlexColumnRenderer": {
                                    "text": { "runs": [{ "text": "Never Gonna Give You Up" }] }
                                  }
                                },
                                {
                                  "musicResponsiveListItemFlexColumnRenderer": {
                                    "text": {
                                      "runs": [
                                        {
                                          "text": "Rick Astley",
                                          "navigationEndpoint": {
                                            "browseEndpoint": { "browseId": "UC1234567890" }
                                          }
                                        },
                                        { "text": " • " },
                                        { "text": "3:33" }
                                      ]
                                    }
                                  }
                                }
                              ]
                            }
                          }]
                        }
                      }]
                    }
                  }
                }
              }]
            }
          }
        }
        """.trimIndent()

        val exploreJson = """
        {
          "contents": {
            "singleColumnBrowseResultsRenderer": {
              "tabs": [{
                "tabRenderer": {
                  "content": {
                    "sectionListRenderer": {
                      "contents": [
                        {
                          "musicCarouselShelfRenderer": {
                            "header": {
                              "musicCarouselShelfBasicHeaderRenderer": {
                                "title": { "runs": [{ "text": "New albums & singles" }] }
                              }
                            },
                            "contents": [{
                              "musicTwoRowItemRenderer": {
                                "title": { "runs": [{ "text": "Midnight Echoes" }] },
                                "subtitle": { "runs": [{ "text": "Album • The Horizon • 2025" }] },
                                "navigationEndpoint": {
                                  "browseEndpoint": { "browseId": "MPREb_12345" }
                                },
                                "thumbnailRenderer": {
                                  "musicThumbnailRenderer": {
                                    "thumbnail": {
                                      "thumbnails": [{ "url": "https://lh3.googleusercontent.com/alb=w226-h226-l90-rj" }]
                                    }
                                  }
                                }
                              }
                            }]
                          }
                        },
                        {
                          "musicCarouselShelfRenderer": {
                            "header": {
                              "musicCarouselShelfBasicHeaderRenderer": {
                                "title": { "runs": [{ "text": "Trending playlists" }] }
                              }
                            },
                            "contents": [{
                              "musicTwoRowItemRenderer": {
                                "title": { "runs": [{ "text": "Global Hit List" }] },
                                "subtitle": { "runs": [{ "text": "YouTube Music • 50 songs" }] },
                                "navigationEndpoint": {
                                  "browseEndpoint": { "browseId": "VLPLGLOBAL50" }
                                },
                                "thumbnailRenderer": {
                                  "musicThumbnailRenderer": {
                                    "thumbnail": {
                                      "thumbnails": [{ "url": "https://lh3.googleusercontent.com/pl=w226-h226-l90-rj" }]
                                    }
                                  }
                                }
                              }
                            }]
                          }
                        }
                      ]
                    }
                  }
                }
              }]
            }
          }
        }
        """.trimIndent()

        val feed = ytmClient.parseExploreHomeFeeds(exploreJson, chartsJson)

        assertEquals(1, feed.trendingSongs.size)
        assertEquals("Never Gonna Give You Up", feed.trendingSongs[0].title)
        assertEquals("Rick Astley", feed.trendingSongs[0].artist)
        assertEquals(213_000L, feed.trendingSongs[0].durationMs)
        assertEquals(1, feed.trendingSongs[0].rank)
        assertTrue(feed.trendingSongs[0].artworkUrl.contains("=w544-h544-l90-rj"))

        assertEquals(1, feed.newAndTopAlbums.size)
        assertEquals("MPREb_12345", feed.newAndTopAlbums[0].id)
        assertEquals("2025", feed.newAndTopAlbums[0].year)

        assertEquals(1, feed.trendingPlaylists.size)
        assertEquals("VLPLGLOBAL50", feed.trendingPlaylists[0].id)
        assertEquals("50 songs", feed.trendingPlaylists[0].trackCountLabel)
    }

    @Test
    fun spotifyEmbedHtmlParser_extractsNextDataPlaylistTracksAndCover() {
        val html = """
        <!doctype html>
        <html>
        <head><title>Spotify</title></head>
        <body>
        <script id="__NEXT_DATA__" type="application/json">
        {
          "props": {
            "pageProps": {
              "state": {
                "data": {
                  "entity": {
                    "type": "playlist",
                    "name": "Top 50 - Global",
                    "subtitle": "Spotify",
                    "visualIdentity": {
                      "image": [
                        { "url": "https://i.scdn.co/image/small", "maxWidth": 300, "maxHeight": 300 },
                        { "url": "https://i.scdn.co/image/large", "maxWidth": 640, "maxHeight": 640 }
                      ]
                    },
                    "trackList": [
                      {
                        "uri": "spotify:track:4cOdK2wGLETKBW3PvgPWqT",
                        "title": "Blinding Lights",
                        "subtitle": "The Weeknd",
                        "duration": 200040,
                        "isExplicit": false
                      },
                      {
                        "uri": "spotify:track:7qiZfU4dY1lWllzX7mPBI3",
                        "title": "Shape of You",
                        "subtitle": "Ed Sheeran",
                        "duration": 233712,
                        "isExplicit": false
                      }
                    ]
                  }
                }
              }
            }
          }
        }
        </script>
        </body>
        </html>
        """.trimIndent()

        val page = spotifyClient.parseSpotifyEmbedHtml(html, ExploreDetailType.PLAYLIST, "37i9dQZEVXbMDoHDwVN2tF")
        assertNotNull(page)
        assertEquals("Top 50 - Global", page!!.title)
        assertEquals("https://i.scdn.co/image/large", page.artworkUrl)
        assertEquals(2, page.tracks.size)
        assertEquals("Blinding Lights", page.tracks[0].title)
        assertEquals("The Weeknd", page.tracks[0].artist)
        assertEquals(200_040L, page.tracks[0].durationMs)
        assertEquals("sp_4cOdK2wGLETKBW3PvgPWqT", page.tracks[0].spotifyTrackId)

        val audioTrack = page.tracks[0].toAudioTrack(cachedYtmVideoId = "fHI8X4OXluQ")
        assertEquals(TrackSourceType.SPOTIFY_REFERENCE, audioTrack.sourceType)
        assertEquals("Blinding Lights", audioTrack.title)
        assertEquals("https://i.scdn.co/image/large", audioTrack.artworkUri)
        assertEquals("fHI8X4OXluQ", audioTrack.youtubeVideoId)
    }

    @Test
    fun deezerAndItunesFallbackParsers_extractSongsAndAlbumsCleanly() {
        val deezerChart = """
        {
          "tracks": {
            "data": [{
              "id": 999111,
              "title": "Starboy",
              "duration": 230,
              "artist": { "name": "The Weeknd" },
              "album": { "title": "Starboy", "cover_xl": "https://e-cdns-images.dzcdn.net/starboy.jpg" }
            }]
          },
          "albums": {
            "data": [{
              "id": 555222,
              "title": "After Hours",
              "release_date": "2020-03-20",
              "nb_tracks": 14,
              "cover_xl": "https://e-cdns-images.dzcdn.net/afterhours.jpg",
              "artist": { "name": "The Weeknd" }
            }]
          }
        }
        """.trimIndent()

        val chartFeed = spotifyClient.parseDeezerChartJson(deezerChart)
        assertNotNull(chartFeed)
        assertEquals(1, chartFeed!!.trendingSongs.size)
        assertEquals(230_000L, chartFeed.trendingSongs[0].durationMs)
        assertEquals("dz_999111", chartFeed.trendingSongs[0].spotifyTrackId)
        assertEquals(1, chartFeed.newAndTopAlbums.size)
        assertEquals("2020", chartFeed.newAndTopAlbums[0].year)

        val itunesJson = """
        {
          "results": [{
            "wrapperType": "track",
            "trackId": 1440857781,
            "collectionId": 1440857780,
            "trackName": "Save Your Tears",
            "artistName": "The Weeknd",
            "collectionName": "After Hours",
            "trackTimeMillis": 215626,
            "releaseDate": "2020-03-20T12:00:00Z",
            "artworkUrl100": "https://is1-ssl.mzstatic.com/image/thumb/100x100bb.jpg"
          }]
        }
        """.trimIndent()
        val itunesRes = spotifyClient.parseItunesSearchJson(itunesJson, "Save Your Tears", ExploreSearchCategory.SONGS)
        assertEquals(1, itunesRes.songs.size)
        assertEquals("Save Your Tears", itunesRes.songs[0].title)
        assertTrue(itunesRes.songs[0].artworkUrl.contains("600x600bb"))
    }

    @Test
    fun trackMatcher_prefersOfficialTopicAudioWithinDurationWindowOverSlowedOrLongVideo() {
        val candidates = listOf(
            ExploreTrack(
                id = "ytm_slowed",
                source = ExploreSource.YTM,
                title = "Blinding Lights (Slowed + Reverb)",
                artist = "Reverb Vibes",
                durationMs = 240_000L,
                youtubeVideoId = "SLOWED12345"
            ),
            ExploreTrack(
                id = "ytm_video",
                source = ExploreSource.YTM,
                title = "Blinding Lights (Official Music Video)",
                artist = "The Weeknd",
                durationMs = 263_000L, // +63s long cinematic intro!
                youtubeVideoId = "VIDEO123456"
            ),
            ExploreTrack(
                id = "ytm_live",
                source = ExploreSource.YTM,
                title = "Blinding Lights (Live Acoustic Cover)",
                artist = "The Weeknd",
                durationMs = 202_000L,
                youtubeVideoId = "LIVE1234567"
            ),
            ExploreTrack(
                id = "ytm_official",
                source = ExploreSource.YTM,
                title = "Blinding Lights",
                artist = "The Weeknd - Topic",
                durationMs = 201_000L, // within ±8s of 200_040ms
                youtubeVideoId = "fHI8X4OXluQ",
                isOfficialTopicAudio = true
            )
        )

        val winner = TrackMatcher.rankBestCandidate(
            targetTitle = "Blinding Lights",
            targetArtist = "The Weeknd",
            targetDurationMs = 200_040L,
            candidates = candidates
        )
        assertNotNull(winner)
        assertEquals("fHI8X4OXluQ", winner!!.youtubeVideoId)
    }

    @Test
    fun trackMatcher_honorsExplicitSlowedReverbRequestWhenInTargetTitle() {
        val candidates = listOf(
            ExploreTrack(
                id = "ytm_orig",
                source = ExploreSource.YTM,
                title = "Oba Enakal",
                artist = "Kovizz Audio",
                durationMs = 210_000L,
                youtubeVideoId = "ORIG1234567",
                isOfficialTopicAudio = true
            ),
            ExploreTrack(
                id = "ytm_slow",
                source = ExploreSource.YTM,
                title = "Oba Enakal (slowed+reverb)",
                artist = "Kovizz Audio",
                durationMs = 257_000L,
                youtubeVideoId = "SLOWED98765"
            )
        )

        val winner = TrackMatcher.rankBestCandidate(
            targetTitle = "Oba Enakal (slowed+reverb)",
            targetArtist = "Kovizz Audio",
            targetDurationMs = 257_000L,
            candidates = candidates
        )
        assertNotNull(winner)
        assertEquals("SLOWED98765", winner!!.youtubeVideoId)
    }

    @Test
    fun spotifyUrlDetectionAndParsing_handlesTracksAlbumsPlaylistsAndShortLinks() {
        assertTrue(spotifyClient.isSpotifyUrl("https://open.spotify.com/track/4cOdK2wGLETKBW3PvgPWqT?si=abc"))
        assertTrue(spotifyClient.isSpotifyUrl("https://open.spotify.com/playlist/37i9dQZEVXbMDoHDwVN2tF"))
        assertTrue(spotifyClient.isSpotifyUrl("https://open.spotify.com/album/4yP0hdKOZPNshxUOjY0cZj"))
        assertTrue(spotifyClient.isSpotifyUrl("https://spotify.link/abc123XYZ"))
        assertTrue(spotifyClient.isSpotifyUrl("spotify:track:4cOdK2wGLETKBW3PvgPWqT"))

        assertEquals(
            "track" to "4cOdK2wGLETKBW3PvgPWqT",
            spotifyClient.parseSpotifyLinkParts("https://open.spotify.com/intl-en/track/4cOdK2wGLETKBW3PvgPWqT?si=123")
        )
        assertEquals(
            "playlist" to "37i9dQZEVXbMDoHDwVN2tF",
            spotifyClient.parseSpotifyLinkParts("https://open.spotify.com/playlist/37i9dQZEVXbMDoHDwVN2tF")
        )
        assertEquals(
            "album" to "4yP0hdKOZPNshxUOjY0cZj",
            spotifyClient.parseSpotifyLinkParts("https://open.spotify.com/album/4yP0hdKOZPNshxUOjY0cZj")
        )
    }
}
