plugins {
    id("java-library")
    kotlin("jvm") version "2.1.21"
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

dependencies {
    api(libs.snakeyaml)
}

repositories {
    mavenCentral()
    google()
}
