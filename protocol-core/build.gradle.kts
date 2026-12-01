plugins {
    kotlin("jvm")
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

sourceSets {
    main {
        kotlin.setSrcDirs(listOf("src/main"))
        resources.setSrcDirs(listOf("src/resources"))
    }
    test {
        kotlin.setSrcDirs(listOf("src/test"))
        resources.setSrcDirs(listOf("src/testResources"))
    }
}

dependencies {
    implementation("org.json:json:20240303")
    testImplementation("junit:junit:4.13.2")
}
