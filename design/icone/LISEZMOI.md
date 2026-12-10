# Icône d'origine d'ACAR : gyrophare, version claire

Calques de l'icône adaptative Android (viewBox 108×108, zone sûre de 66 px au centre) :

- `ic_launcher_foreground.svg` : premier plan (boîtier, gyrophare, objectif, point REC), fond transparent.
- Arrière-plan : couleur unie `#F4F6FA`.
- `ic_launcher_monochrome.svg` : calque monochrome pour les icônes à thème (Android 13+). Android ne garde que la forme et applique sa propre teinte.
- `ic_launcher_complet.svg` : icône complète, pour Play Store, README ou site.

Dans l'app, ces calques sont recopiés en vector drawables : `app/src/main/res/drawable/ic_launcher_foreground.xml`, `app/src/main/res/drawable/ic_launcher_monochrome.xml` et la couleur `app/src/main/res/values/ic_launcher_background.xml`. Une modification d'un SVG ici doit y être reportée à la main.

Palette : nuit `#101820`, bleu gyrophare `#2B5BE0`, bleu objectif `#3D7BFF`, ardoise `#3A4656`, rouge REC `#E63B2E`, fond `#F4F6FA`.

