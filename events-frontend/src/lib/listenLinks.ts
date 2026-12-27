import type { Component } from 'vue'
import type { ArtistSummary } from '@/api/types'
import { serviceIcons } from '@/lib/serviceIcons'

export interface ListenLink {
  service: string
  url: string
  icon: Component
}

type ListenUrls = Pick<
  ArtistSummary,
  'bandcampUrl' | 'youtubeUrl' | 'spotifyUrl' | 'deezerUrl' | 'soundcloudUrl'
>

/**
 * An act's listening links in the one order the artist page and the line-up share (#7476).
 * Bandcamp is the act's own shop, and YouTube plays without an account (#5486). A DJ's sets are on
 * SoundCloud, so a DJ shows it first.
 */
export function listenLinks(
  artist: ListenUrls | null | undefined,
  role?: string | null,
): ListenLink[] {
  const soundcloud = {
    service: 'SoundCloud',
    url: artist?.soundcloudUrl,
    icon: serviceIcons.soundcloud,
  }
  const others = [
    { service: 'Bandcamp', url: artist?.bandcampUrl, icon: serviceIcons.bandcamp },
    { service: 'YouTube', url: artist?.youtubeUrl, icon: serviceIcons.youtube },
    { service: 'Spotify', url: artist?.spotifyUrl, icon: serviceIcons.spotify },
    { service: 'Deezer', url: artist?.deezerUrl, icon: serviceIcons.deezer },
  ]
  const ordered = role === 'DJ' ? [soundcloud, ...others] : [...others, soundcloud]
  return ordered.filter((link): link is ListenLink => Boolean(link.url))
}
