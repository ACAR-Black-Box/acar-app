# Publier une version

Chaque tag `vX.Y.Z` poussé sur GitHub déclenche `.github/workflows/release.yml` : tests, vérification « sans Google », APK de release signé, puis Release GitHub nommée d'après le tag, avec l'APK et son empreinte SHA-256.

## Numéro de version

- `versionName` = `X.Y.Z` ; `versionCode` = `X*10000 + Y*100 + Z`.
- `Y` et `Z` vont de 0 à 99. Un tag d'une autre forme (`1.2.3`, `v1.2`, `v1.2.3-rc1`, `v1.100.0`…) fait échouer la release avant toute publication.
- Le calcul est dans `buildSrc/src/main/kotlin/AppVersion.kt`. Hors tag, le build porte la version de développement `0.0.0-dev`.
- Pour construire localement une version donnée : `./gradlew assembleRelease -Pacar.versionTag=v1.2.3`.

## Publier

```sh
git tag v0.1.0
git push origin v0.1.0
```

Le dépôt doit être public pour que les utilisateurs puissent télécharger les Releases.

## Clé de signature (une seule fois, à la main, hors CI)

La clé signe toutes les versions : la perdre oblige chaque utilisateur à désinstaller puis réinstaller l'app. Le certificat ne porte que le nom du projet.

1. Générer le keystore (RSA 4096, 30 ans) :

   ```sh
   keytool -genkeypair -v \
     -keystore acar-release.p12 -storetype PKCS12 \
     -alias acar -keyalg RSA -keysize 4096 -validity 10957 \
     -dname "CN=ACAR, O=ACAR"
   ```

   Avec PKCS12, le mot de passe du keystore sert aussi de mot de passe de la clé.

2. Créer les secrets de l'organisation GitHub « ACAR-Black-Box », accessibles au dépôt `acar-app` :

   | Secret                   | Valeur                                   |
   | ------------------------ | ---------------------------------------- |
   | `ACAR_KEYSTORE_BASE64`   | `base64 -w0 acar-release.p12`            |
   | `ACAR_KEYSTORE_PASSWORD` | mot de passe du keystore                 |
   | `ACAR_KEY_PASSWORD`      | mot de passe de la clé (le même en PKCS12) |

   L'alias `acar` n'est pas un secret : il est écrit dans `.github/workflows/release.yml`. En secret, GitHub masquerait chaque « acar » des journaux.

3. Garder une copie chiffrée du keystore et de ses mots de passe hors ligne, puis effacer le fichier en clair.

Aucun keystore ni mot de passe ne doit entrer dans le dépôt (`.gitignore` exclut `*.jks`, `*.keystore` et `*.p12`).
