# ACAR (app)

L'app Android d'ACAR : elle filme ou enregistre le son et confie chaque morceau à un serveur auto-hébergé, pour que l'enregistrement survive à la perte du téléphone. Les termes sont en français ; le nom utilisé dans le code est indiqué entre parenthèses.

## Langage

**Discrétion** (`Discretion`) :
Le fait que l'app ne rende pas évident, au premier coup d'œil, ce qu'elle fait. C'est un choix de l'utilisateur, obtenu en prenant une **Icône alternative** ; par défaut, l'app s'affiche ouvertement. Ce n'est jamais une dissimulation : l'app ne cache pas son existence.
_À éviter_ : camouflage, furtivité, mode caché

**Icône d'origine** (`DefaultIcon`) :
L'icône avec laquelle l'app s'installe ; elle est volontairement reconnaissable et dit ce qu'est ACAR.
_À éviter_ : icône principale, logo

**Icône alternative** (`AlternateIcon`) :
Une icône et un nom de lanceur, choisis ensemble dans les réglages à la place de l'**Icône d'origine** et du nom « ACAR », pour obtenir la **Discrétion**.
_À éviter_ : déguisement, skin, thème

**Mode** (`CaptureMode`) :
Ce que l'app capte : **Vidéo** (image et son) ou **Audio** (son seul, écran noir). L'utilisateur choisit le mode avant d'enregistrer.
_À éviter_ : type d'enregistrement, format
