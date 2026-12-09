# ACAR

ACAR filme ou enregistre le son et confie chaque morceau à un serveur auto-hébergé, pour que l'enregistrement survive à la perte du téléphone. Vocabulaire : [`GLOSSARY.md`](GLOSSARY.md).

> État actuel : squelette. L'app s'ouvre sur un viseur d'appareil photo ; rien n'est encore enregistré ni envoyé.

## Installer

Télécharger `acar-vX.Y.Z.apk` depuis la page [Releases](https://github.com/ACAR-Black-Box/acar-app/releases) et l'installer. Android 8 ou plus ; Google Play Services n'est pas nécessaire. Une nouvelle version s'installe par-dessus l'ancienne.

## Développer

Pile : Kotlin, Jetpack Compose, CameraX, un seul module Gradle (`app`). Il faut un JDK 17 ou plus et le SDK Android ; Gradle télécharge lui-même le JDK 21 qui sert à lancer les tests Robolectric.

```sh
./gradlew :buildSrc:test :app:testDebugUnitTest   # tests
./gradlew :app:verifyNoGoogleServices              # échoue si Play Services ou Firebase apparaît
./gradlew :app:assembleDebug                       # APK de debug
```

L'icône d'origine provisoire se remplace en changeant seulement ses deux calques : `app/src/main/res/drawable/ic_launcher_foreground.xml` et `ic_launcher_monochrome.xml` (fond : `values/ic_launcher_background.xml`).

Publier une version : voir [`docs/release.md`](docs/release.md).

## Licence

ACAR est un logiciel libre : vous pouvez le redistribuer et le modifier selon les termes de la GNU General Public License publiée par la Free Software Foundation, soit la version 3 de la licence, soit (à votre choix) toute version ultérieure (`GPL-3.0-or-later`). Texte complet : [`LICENSE`](LICENSE).
