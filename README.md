# ACAR

ACAR filme ou enregistre le son et confie chaque Segment à un serveur auto-hébergé, pour que l'enregistrement survive à la perte du téléphone. Vocabulaire : [`GLOSSARY.md`](GLOSSARY.md).

> État actuel : l'app s'appaire avec un serveur [acar-server](https://github.com/ACAR-Black-Box/acar-server) par QR code, puis filme en Segments chiffrés pour ce serveur, gardés sur le téléphone ; rien n'est encore envoyé (#10).

## Installer

Télécharger `acar-vX.Y.Z.apk` depuis la page [Releases](https://github.com/ACAR-Black-Box/acar-app/releases) et l'installer. Android 8 ou plus ; Google Play Services n'est pas nécessaire. Une nouvelle version s'installe par-dessus l'ancienne.

## Développer

Pile : Kotlin, Jetpack Compose, CameraX, MediaCodec, media3-muxer, Tink, OkHttp, ZXing (lecture des QR codes, sans Play Services). Modules Gradle : `app`, `recording-format` (format des Segments et chiffrement, JVM pur, partagé avec les outils) et `tools` (outils de développement). Il faut un JDK 17 ou plus et le SDK Android ; Gradle télécharge lui-même le JDK 21 qui sert à lancer les tests Robolectric.

```sh
./gradlew :buildSrc:test :app:testDebugUnitTest   # tests
./gradlew verifySegments -Psegments=<dossier> -Pkey=<clé du serveur>  # ouvre et recolle un Enregistrement réel
./gradlew :app:verifyNoGoogleServices              # échoue si Play Services ou Firebase apparaît
./gradlew :app:assembleDebug                       # APK de debug
```

L'icône d'origine (gyrophare sur un appareil photo) a ses sources SVG dans [`design/icone/`](design/icone/LISEZMOI.md). Dans l'app, elle tient en deux calques, `app/src/main/res/drawable/ic_launcher_foreground.xml` et `ic_launcher_monochrome.xml`, et une couleur de fond, `values/ic_launcher_background.xml`.

Format des Segments, partagé avec le serveur : [`docs/segment-format.md`](docs/segment-format.md). Vérifier un Enregistrement filmé sur un téléphone : [`docs/verifier-un-enregistrement.md`](docs/verifier-un-enregistrement.md).

Publier une version : voir [`docs/release.md`](docs/release.md).

## Licence

ACAR est un logiciel libre : vous pouvez le redistribuer et le modifier selon les termes de la GNU General Public License publiée par la Free Software Foundation, soit la version 3 de la licence, soit (à votre choix) toute version ultérieure (`GPL-3.0-or-later`). Texte complet : [`LICENSE`](LICENSE).
