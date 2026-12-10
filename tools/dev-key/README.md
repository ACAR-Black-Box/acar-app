# Clé de développement

`development-private-key.hex` est la clé privée X25519 (32 octets en hexadécimal) qui ouvre les Segments enregistrés par un build **debug** : sa clé publique est compilée dans `app/src/debug/`. Elle est publique, donc elle ne protège rien : aucun build release ne doit chiffrer avec elle (voir #8 et #9).
