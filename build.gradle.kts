// Top-level build file where you can add configuration options common to all sub-projects/modules.
buildscript {
  repositories {
    mavenCentral()
  }
  dependencies {
    // Align build-time transitive dependencies used by the Android Gradle Plugin.
    classpath(platform("org.bouncycastle:bc-jdk18on-bom:1.85"))
    constraints {
      classpath("org.apache.httpcomponents:httpclient:4.5.14") {
        because("Android SDK tooling pulls an older client through httpmime.")
      }
      classpath("org.apache.commons:commons-lang3:3.18.0") {
        because("Use a patched version with commons-compress in SDK tooling.")
      }
      classpath("com.google.guava:guava:33.8.0-jre") {
        because("Fixes GHSA/Dependabot #55 in AGP buildscript classpath.")
      }
      classpath("org.bitbucket.b_c:jose4j:0.9.6") {
        because("Fixes CVE-2024-29371 / Dependabot #14 in AGP buildscript classpath.")
      }
      classpath("org.jdom:jdom2:2.0.6.1") {
        because("Fixes CVE-2021-33813 / Dependabot #12 in AGP buildscript classpath.")
      }
    }
  }
}

plugins {
  alias(libs.plugins.android.application) apply false
  alias(libs.plugins.kotlin.compose) apply false
  alias(libs.plugins.google.devtools.ksp) apply false
  alias(libs.plugins.secrets) apply false
  alias(libs.plugins.google.services) apply false
}
