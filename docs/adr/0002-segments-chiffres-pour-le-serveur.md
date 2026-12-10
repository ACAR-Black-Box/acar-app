# Segments chiffrés pour le serveur, illisibles par le téléphone

Chaque Segment est chiffré, dès sa création, avec une clé aléatoire qui lui est propre ; cette clé est elle-même chiffrée avec la clé publique du serveur, reçue à l'appairage. Le téléphone ne garde donc que des Segments qu'il ne sait pas relire : seul le serveur appairé peut les déchiffrer. Nous avons écarté le chiffrement par une clé du Keystore Android, qui était le plan initial : le serveur n'aurait jamais pu lire les Segments, il aurait fallu les déchiffrer sur le téléphone avant l'envoi, et un téléphone déverrouillé de force aurait livré tout ce qui n'était pas encore parti. Ce choix rend aussi la confidentialité des Segments indépendante du transport, que l'ADR 0001 du serveur laisse en HTTP simple quand l'Hébergeur passe par un tunnel.

## Conséquences

- Pas d'Enregistrement sans appairage : sans clé publique de serveur, il n'y a rien avec quoi chiffrer. L'app n'ouvre l'écran du viseur qu'une fois appairée.
- Le serveur doit fournir une clé publique de chiffrement à l'appairage et garder la clé privée correspondante ; la perdre rend illisibles les Segments pas encore déchiffrés.
- Le téléphone ne peut pas produire de copie lisible à partir de ses Segments : une copie dans la galerie (#12) doit être écrite par un autre chemin, au moment de l'enregistrement.
- Un Segment se chiffre sans le Keystore : celui-ci n'est pas fait pour chiffrer plusieurs mégaoctets toutes les deux secondes.
- Le schéma est HPKE (RFC 9180), suite DHKEM X25519 / HKDF-SHA256 / AES-256-GCM, un chiffrement indépendant par Segment : Tink côté app (l'API HPKE d'Android n'existe qu'à partir de l'API 37), `crypto/hpke` de la bibliothèque standard Go côté serveur. L'en-tête en clair du Segment (version du format, Enregistrement, numéro, heure de capture, mode) est authentifié avec les données.
