plugins { id("com.android.application") }

android {
    namespace = "com.e2e.handler"
    compileSdk = 35
    buildToolsVersion = "35.0.0"
    defaultConfig { minSdk = 26; targetSdk = 35 }
    flavorDimensions += "handler"
    productFlavors {
        create("pdfa") { dimension = "handler"; applicationId = "com.e2e.handler.pdfa"
            resValue("string", "app_name", "Test PDF A"); manifestPlaceholders["label"] = "Test PDF A" }
        create("pdfb") { dimension = "handler"; applicationId = "com.e2e.handler.pdfb"
            resValue("string", "app_name", "Test PDF B"); manifestPlaceholders["label"] = "Test PDF B" }
        create("imga") { dimension = "handler"; applicationId = "com.e2e.handler.imga"
            resValue("string", "app_name", "Test Image A"); manifestPlaceholders["label"] = "Test Image A" }
        create("imgb") { dimension = "handler"; applicationId = "com.e2e.handler.imgb"
            resValue("string", "app_name", "Test Image B"); manifestPlaceholders["label"] = "Test Image B" }
        create("vid") { dimension = "handler"; applicationId = "com.e2e.handler.vid"
            resValue("string", "app_name", "Test Video"); manifestPlaceholders["label"] = "Test Video" }
        create("zipx") { dimension = "handler"; applicationId = "com.e2e.handler.zipx"
            resValue("string", "app_name", "Test Archive"); manifestPlaceholders["label"] = "Test Archive" }
        create("doc") { dimension = "handler"; applicationId = "com.e2e.handler.doc"
            resValue("string", "app_name", "Test Docs"); manifestPlaceholders["label"] = "Test Docs" }
    }
}
