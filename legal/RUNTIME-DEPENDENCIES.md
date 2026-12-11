# Runtime dependency inventory

20 November 2026. Resolved production runtime inputs; not a claim that every class survives packaging.

GeckoView has additional nested licences, including LGPL. Its Maven MPL declaration is not the licence of every bundled component.

| Artifact | POM licence | Licence metadata source | Source archive |
|---|---|---|---|
| `androidx.annotation:annotation-experimental:1.6.0` | Apache-2.0 | `androidx.annotation:annotation-experimental:1.6.0` | preserved |
| `androidx.annotation:annotation-jvm:1.11.0` | Apache-2.0 | `androidx.annotation:annotation-jvm:1.11.0` | preserved |
| `androidx.arch.core:core-common:2.2.0` | Apache-2.0 | `androidx.arch.core:core-common:2.2.0` | preserved |
| `androidx.arch.core:core-runtime:2.2.0` | Apache-2.0 | `androidx.arch.core:core-runtime:2.2.0` | preserved |
| `androidx.collection:collection-jvm:1.7.0` | Apache-2.0 | `androidx.collection:collection-jvm:1.7.0` | preserved |
| `androidx.concurrent:concurrent-futures:1.2.0` | Apache-2.0 | `androidx.concurrent:concurrent-futures:1.2.0` | preserved |
| `androidx.core:core-viewtree:1.0.0` | Apache-2.0 | `androidx.core:core-viewtree:1.0.0` | preserved |
| `androidx.core:core:1.19.1` | Apache-2.0 | `androidx.core:core:1.19.1` | preserved |
| `androidx.exifinterface:exifinterface:1.3.6` | Apache-2.0 | `androidx.exifinterface:exifinterface:1.3.6` | preserved |
| `androidx.interpolator:interpolator:1.0.0` | Apache-2.0 | `androidx.interpolator:interpolator:1.0.0` | preserved |
| `androidx.lifecycle:lifecycle-common-jvm:2.11.0` | Apache-2.0 | `androidx.lifecycle:lifecycle-common-jvm:2.11.0` | preserved |
| `androidx.lifecycle:lifecycle-process:2.11.0` | Apache-2.0 | `androidx.lifecycle:lifecycle-process:2.11.0` | preserved |
| `androidx.lifecycle:lifecycle-runtime-android:2.11.0` | Apache-2.0 | `androidx.lifecycle:lifecycle-runtime-android:2.11.0` | preserved |
| `androidx.media3:media3-common:1.11.1` | Apache-2.0 | `androidx.media3:media3-common:1.11.1` | preserved |
| `androidx.media3:media3-container:1.11.1` | Apache-2.0 | `androidx.media3:media3-container:1.11.1` | preserved |
| `androidx.media3:media3-database:1.11.1` | Apache-2.0 | `androidx.media3:media3-database:1.11.1` | preserved |
| `androidx.media3:media3-datasource:1.11.1` | Apache-2.0 | `androidx.media3:media3-datasource:1.11.1` | preserved |
| `androidx.media3:media3-decoder:1.11.1` | Apache-2.0 | `androidx.media3:media3-decoder:1.11.1` | preserved |
| `androidx.media3:media3-exoplayer-hls:1.11.1` | Apache-2.0 | `androidx.media3:media3-exoplayer-hls:1.11.1` | preserved |
| `androidx.media3:media3-exoplayer:1.11.1` | Apache-2.0 | `androidx.media3:media3-exoplayer:1.11.1` | preserved |
| `androidx.media3:media3-extractor:1.11.1` | Apache-2.0 | `androidx.media3:media3-extractor:1.11.1` | preserved |
| `androidx.profileinstaller:profileinstaller:1.4.0` | Apache-2.0 | `androidx.profileinstaller:profileinstaller:1.4.0` | preserved |
| `androidx.startup:startup-runtime:1.1.1` | Apache-2.0 | `androidx.startup:startup-runtime:1.1.1` | preserved |
| `androidx.tracing:tracing:1.2.0` | Apache-2.0 | `androidx.tracing:tracing:1.2.0` | preserved |
| `androidx.versionedparcelable:versionedparcelable:1.1.1` | Apache-2.0 | `androidx.versionedparcelable:versionedparcelable:1.1.1` | preserved |
| `com.google.guava:failureaccess:1.0.2` | Apache-2.0 | `com.google.guava:guava-parent:26.0-android` | preserved |
| `com.google.guava:guava:33.3.1-android` | Apache-2.0 | `com.google.guava:guava-parent:33.3.1-android` | preserved |
| `com.google.guava:listenablefuture:9999.0-empty-to-avoid-conflict-with-guava` | Apache-2.0 | `com.google.guava:guava-parent:26.0-android` | metadata-only artifact; no compiled code |
| `org.jetbrains.kotlin:kotlin-stdlib:2.4.21` | Apache-2.0 | `org.jetbrains.kotlin:kotlin-stdlib:2.4.21` | preserved |
| `org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0` | Apache-2.0 | `org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0` | preserved |
| `org.jetbrains.kotlinx:kotlinx-coroutines-core-jvm:1.9.0` | Apache-2.0 | `org.jetbrains.kotlinx:kotlinx-coroutines-core-jvm:1.9.0` | preserved |
| `org.jetbrains:annotations:23.0.0` | Apache-2.0 | `org.jetbrains:annotations:23.0.0` | preserved |
| `org.jspecify:jspecify:1.0.0` | Apache-2.0 | `org.jspecify:jspecify:1.0.0` | preserved |
| `org.mozilla.geckoview:geckoview:162.0.20261204170453` | MPL-2.0 | `org.mozilla.geckoview:geckoview:162.0.20261204170453` | full engine source preserved; exact revision verified |
| `org.yaml:snakeyaml:2.2` | Apache-2.0 | `org.yaml:snakeyaml:2.2` | preserved |

Exact artifact/source/POM SHA-256 values and dependency edges are in `runtime-inventory.json`.
JUnit, Gradle, the Android Gradle Plugin and test tooling are not part of this runtime closure.
The empty listenablefuture compatibility artifact may not publish a source archive; inspect its actual class contents.
