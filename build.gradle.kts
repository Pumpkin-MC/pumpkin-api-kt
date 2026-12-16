import com.vanniktech.maven.publish.MavenPublishBaseExtension

plugins {
    base
    alias(libs.plugins.kotlinJvm) apply false
    alias(libs.plugins.kotlinMultiplatform) apply false
    alias(libs.plugins.kotlinSamWithReceiver) apply false
    alias(libs.plugins.mavenPublish) apply false
}

tasks.named("build") {
    dependsOn(":api:build", ":gradle-plugin:build")
}

tasks.named("clean") {
    dependsOn(":api:clean", ":gradle-plugin:clean")
}

subprojects {
    plugins.withId("com.vanniktech.maven.publish") {
        extensions.configure<MavenPublishBaseExtension> {
            publishToMavenCentral(automaticRelease = true)

            if (providers.gradleProperty("signingInMemoryKey").isPresent ||
                providers.gradleProperty("signing.keyId").isPresent
            ) {
                signAllPublications()
            }

            pom {
                url.set("https://github.com/Pumpkin-MC/pumpkin-api-kt")
                licenses {
                    license {
                        name.set("MIT")
                        url.set("https://github.com/Pumpkin-MC/pumpkin-api-kt/blob/master/LICENSE-MIT")
                    }
                    license {
                        name.set("Apache-2.0")
                        url.set("https://github.com/Pumpkin-MC/pumpkin-api-kt/blob/master/LICENSE-APACHE")
                    }
                }
                developers {
                    developer {
                        id.set("Pumpkin-MC")
                        name.set("Pumpkin Contributors")
                        url.set("https://github.com/Pumpkin-MC")
                    }
                }
                scm {
                    url.set("https://github.com/Pumpkin-MC/pumpkin-api-kt")
                    connection.set("scm:git:git://github.com/Pumpkin-MC/pumpkin-api-kt.git")
                    developerConnection.set("scm:git:ssh://git@github.com/Pumpkin-MC/pumpkin-api-kt.git")
                }
            }
        }
    }
}

