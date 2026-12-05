package it.finanze.app

/** Risposta di esempio di GET /repos/{owner}/{repo}/releases: due release valide, una bozza, un tag non semver. */
const val RELEASES_JSON = """[
  {"tag_name":"v0.3.1","draft":false,"prerelease":false,"published_at":"2026-12-10T09:00:00Z","body":"### Correzioni\n- Foto","assets":[{"id":11,"name":"moneta-0.3.1.apk","size":8600000},{"id":12,"name":"note.txt","size":3}]},
  {"tag_name":"v0.3.0","draft":false,"prerelease":false,"published_at":"2026-12-04T09:00:00Z","body":null,"assets":[{"id":10,"name":"moneta-0.3.0.apk","size":8500000}]},
  {"tag_name":"v0.4.0","draft":true,"prerelease":false,"published_at":null,"body":"bozza","assets":[]},
  {"tag_name":"prova","draft":false,"prerelease":false,"published_at":"2026-12-01T09:00:00Z","body":"","assets":[]}
]"""
