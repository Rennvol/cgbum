import io.github.keiyoushi.gradle.api.ContentWarning

plugins {
    alias(kei.plugins.extension)
}

keiyoushi {
    name = "MagaDaxX"
    versionCode = 8
    contentWarning = ContentWarning.SAFE

    source {
        name = "MagaDaxX"
        lang = "id"
        baseUrl = "https://mangadex.org"
        id = 985734201847562311L
    }

    source {
        name = "MagaDaxX (Mus World)"
        lang = "id"
        baseUrl = "https://mangadex.org"
        id = 985734201847562313L
    }
}
