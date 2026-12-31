-- AU PHEV Co-Pilot D1 Migration 0003: In-App Auto-Update Release Registry (Cloudflare R2 backed)

CREATE TABLE IF NOT EXISTS app_releases (
    version_code INTEGER PRIMARY KEY,
    version_name TEXT NOT NULL,
    channel TEXT NOT NULL DEFAULT 'stable',
    min_supported_version_code INTEGER NOT NULL DEFAULT 1,
    force_update INTEGER NOT NULL DEFAULT 0,
    file_name TEXT NOT NULL UNIQUE,
    r2_key TEXT NOT NULL,
    sha256 TEXT NOT NULL,
    file_size_bytes INTEGER NOT NULL,
    abi TEXT NOT NULL DEFAULT 'arm64-v8a',
    changelog_zh TEXT NOT NULL DEFAULT '',
    changelog_en TEXT NOT NULL DEFAULT '',
    is_active INTEGER NOT NULL DEFAULT 1,
    published_at INTEGER NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_app_releases_channel_code
    ON app_releases(channel, is_active, version_code DESC);
