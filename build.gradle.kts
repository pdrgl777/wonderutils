plugins {
    java
}

group = "br.wonder"
version = "1.1.0"

repositories {
    mavenCentral()
    maven("https://repo.papermc.io/repository/maven-public/")
    maven("https://jitpack.io")
}

dependencies {
    // ".build.+" pega a build mais nova do Paper 26.3
    compileOnly("io.papermc.paper:paper-api:26.3.build.+")
    // API do HeadDB (plugin separado, opcional): a biblioteca de cabeças pesquisa por ele
    compileOnly("com.github.SilentDevelopment.HeadDB:headdb-api:7.0.0-rc.8")
}

java {
    toolchain.languageVersion.set(JavaLanguageVersion.of(25))
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    options.release.set(25)
}

tasks.processResources {
    filteringCharset = "UTF-8"
}
