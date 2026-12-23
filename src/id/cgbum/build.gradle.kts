import io.github.keiyoushi.gradle.api.ContentWarning

plugins {
    alias(kei.plugins.extension)
}

keiyoushi {
    name = "CGBUM"
    versionCode = 10
    contentWarning = ContentWarning.MIXED

    source {
        baseUrl = "https://cgbum.com"
        lang = "id"
        id = 985734201847562310L
    }

    deeplink {
        path("/komik/..*")
        path("/baca/..*")
    }
}
