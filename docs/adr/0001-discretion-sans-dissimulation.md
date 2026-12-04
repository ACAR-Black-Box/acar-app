# Discrétion, pas dissimulation

ACAR s'installe sous son nom, avec une icône d'origine volontairement reconnaissable ; l'utilisateur qui veut qu'elle ne rende pas évident ce qu'elle fait au premier coup d'œil choisit une icône alternative dans les réglages. Son identifiant de paquet (`io.github.acar_black_box.app`) et sa source de distribution publique (organisation GitHub « ACAR-Black-Box », Releases, F-Droid plus tard) disent ouvertement ce qu'elle est. Nous avons choisi ce niveau parce que la cible est l'utilisateur que la présence d'une telle app gênerait vis-à-vis de son entourage, pas un adversaire qui fouille ou analyse le téléphone, et parce qu'une app libre publiée sur un dépôt public ne peut de toute façon pas se cacher d'une analyse technique.

## Conséquences

- Ne pas « durcir » la discrétion (nom d'app système, identifiant neutre, app masquée du lanceur) sans revoir cette décision : cela n'apporterait rien contre une analyse et gênerait l'utilisateur lui-même.
- L'identifiant de paquet ne peut plus changer après la première release sans casser les mises à jour.
