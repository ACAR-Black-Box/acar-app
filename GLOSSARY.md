# ACAR (app)

L'app Android d'ACAR : elle filme ou enregistre le son et confie chaque **Segment** à un serveur auto-hébergé, pour que l'enregistrement survive à la perte du téléphone. Les termes sont en français ; le nom utilisé dans le code est indiqué entre parenthèses.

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
Ce que l'app capte : **Vidéo** (image et son) ou **Audio** (son seul, écran noir, caméra fermée). L'utilisateur choisit le mode avant d'enregistrer, et l'app retient le dernier choisi d'un lancement à l'autre.
_À éviter_ : type d'enregistrement, format

**Enregistrement** (`Recording`) :
Tout ce qui est capté entre l'appui sur « enregistrer » et l'arrêt. Il finit **terminé** quand l'utilisateur l'arrête (ou que l'app l'arrête proprement, faute de place), ou **interrompu** quand il est coupé net (app tuée, téléphone éteint ou arraché), ce que l'app constate au lancement suivant.
_À éviter_ : session, session d'enregistrement, capture, prise

**Segment** (`Segment`) :
Un court morceau d'un **Enregistrement**, numéroté à partir de 0, lisible seul une fois déchiffré. C'est l'unité qu'on chiffre, qu'on garde sur le téléphone et qu'on envoie.
_À éviter_ : morceau, chunk, fragment, bloc

**Accusé de réception** (`Receipt`) :
La réponse par laquelle le serveur appairé confirme qu'il garde un **Segment** et sait le déchiffrer, en renvoyant son hash. C'est la seule chose qui autorise le téléphone à effacer ce Segment.
_À éviter_ : ack, confirmation, reçu

**Segment refusé** :
Un **Segment** que le serveur a refusé pour une raison que le renvoyer ne changera pas : illisible, en contradiction avec ce qu'il garde déjà. Le téléphone le garde, puisque seul un **Accusé de réception** permet de l'effacer, mais il cesse de l'envoyer ; il le retente une seule fois, au lancement suivant de l'app.
_À éviter_ : Segment rejeté, Segment en échec

**Appairage** (`Pairing`) :
Le lien établi entre l'app et un serveur à partir du **Lien d'appairage** de ce serveur ; il donne au téléphone de quoi chiffrer ses **Segments** pour ce serveur et un **Jeton d'envoi** pour les lui envoyer. Sans Appairage, l'app n'enregistre pas. Une app n'est appairée qu'à un serveur à la fois. Se désappairer efface les **Segments** pas encore envoyés, que plus personne ne pourrait envoyer.
_À éviter_ : connexion, connecté, lier, associer

**Lien d'appairage** (`PairingLink`) :
Le lien `acar://pair` qu'un serveur produit pour un seul **Appairage** et pour peu de temps ; il porte l'adresse du serveur, sa clé publique et un jeton à usage unique. On le scanne sous forme de QR code ou on l'ouvre directement sur le téléphone, et l'app demande toujours confirmation avant de s'en servir.
_À éviter_ : QR (pour le contenu), code d'appairage, invitation

**Jeton d'envoi** (`UploadToken`) :
Le secret que le téléphone tire lui-même à l'**Appairage** et remet au serveur ; il lui permet d'envoyer ses **Segments**, et rien d'autre. Il ne quitte jamais le téléphone autrement que vers ce serveur.
_À éviter_ : jeton d'accès, clé d'API, mot de passe
