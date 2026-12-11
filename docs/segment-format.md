# Format d'un Segment et du dossier des Enregistrements

Partagé avec le serveur (acar-server#9 et #10). Le code de référence est dans le module `recording-format` (`SegmentHeader`, `HpkeSegmentSealer`, `SegmentQueue`). Décision : [ADR 0002](adr/0002-segments-chiffres-pour-le-serveur.md).

## Fichier Segment

Un fichier Segment est un en-tête en clair suivi du chiffré HPKE :

| Octets | Champ | Contenu |
| ------ | ----- | ------- |
| 0–3 | magique | `ACAR` en ASCII |
| 4 | version du format | `1` |
| 5–20 | Enregistrement | UUID tiré par le téléphone, 16 octets gros-boutistes |
| 21–24 | numéro | entier non signé gros-boutiste, à partir de 0 |
| 25–32 | heure de début de capture | millisecondes depuis l'époque Unix, selon l'horloge du téléphone, entier signé gros-boutiste |
| 33 | mode | `0` Vidéo, `1` Audio |
| 34–65 | clé encapsulée HPKE | 32 octets (X25519) |
| 66– | chiffré HPKE | le MP4 du Segment, suivi du tag AES-GCM de 16 octets |

- HPKE (RFC 9180), mode base, suite DHKEM(X25519, HKDF-SHA256) / HKDF-SHA256 / AES-256-GCM, un contexte par Segment.
- `info` = les 34 octets de l'en-tête ; données associées (`aad`) vides. Modifier un seul octet de l'en-tête rend le Segment impossible à ouvrir.
- Le contenu clair est un MP4 complet et autonome. En Vidéo : une piste H.264 qui commence sur une image clé, une piste AAC si le son existe, la rotation de l'Enregistrement dans la matrice de la piste vidéo. En Audio : une seule piste AAC (AAC-LC mono, 64 kb/s), sans piste vidéo ni rotation.
- Le SHA-256 du Segment est calculé sur le fichier entier, tel qu'il est envoyé.
- En Vidéo, un Segment commence sur la première image clé passé 2 s ; le son y est coupé pile à l'horodatage de cette image clé : une trame AAC qui commence avant reste dans le Segment précédent, celle qui commence à cet instant ou après ouvre le suivant. Les Segments d'un Enregistrement se recollent ainsi sans trou ni décalage (`ffmpeg -f concat -c copy`). Dans un MP4, le décalage du son par rapport à l'image s'exprime au 1/10 000 s près.
- En Audio, toute trame AAC se lit seule : le premier Segment commence sur la première trame AAC, et un Segment commence sur la première trame AAC dont l'horodatage est à 2 s ou plus du début du Segment en cours. Chaque trame est dans un seul Segment, et la dernière d'un Segment dure jusqu'au début du suivant : les Segments se recollent sans trou ni recouvrement.

Côté Go : `crypto/hpke`, `info` = en-tête, `aad` vide.

## Dossier des Enregistrements

Dans le stockage privé de l'app : `files/recordings/<Enregistrement>/`. Le dossier est la seule source de vérité de la file d'envoi.

- `start` : `recording=<UUID>`, `mode=Video|Audio`, `startedAt=<ms Unix>`, une clé par ligne.
- `NNNNNN-<sha256>.segment` : le Segment numéro `NNNNNN`, nommé d'après son SHA-256 en hexadécimal.
- `end` : `status=Finished|Interrupted` (**terminé** ou **interrompu**), `segments=<nombre de Segments>`.

Chaque fichier est écrit sous un nom temporaire en `.tmp`, synchronisé sur le disque, puis renommé, et son dossier synchronisé à son tour : un fichier sous son nom définitif est toujours complet et survit à une coupure de courant. Au lancement, les `.tmp` sont jetés, un dossier sans `start` aussi, et tout Enregistrement sans `end` est clos comme interrompu.

Un Segment n'est effacé qu'à l'Accusé de réception du serveur portant son hash, ou quand l'app se désappaire, d'elle-même ou parce que le serveur a révoqué le téléphone (ADR 0004). Le dossier d'un Enregistrement est effacé quand le serveur a confirmé sa fin et qu'il ne lui reste aucun Segment : `start` d'abord, pour qu'un dossier à moitié effacé ne soit plus pris pour un Enregistrement. Rien d'autre n'est noté : la confirmation d'une fin est renvoyée au processus suivant, et le serveur l'accepte de nouveau.
