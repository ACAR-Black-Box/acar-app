# Clé de développement

`development-private-key.hex` est une clé privée X25519 (32 octets en hexadécimal), publique, donc qui ne protège rien. Elle sert de trousseau de test stable : les tests de l'app et du serveur s'en servent pour sceller et ouvrir des Segments, et on peut la donner à un serveur de dev pour qu'il garde la même clé d'une réinstallation à l'autre.

L'app ne la connaît plus : depuis l'Appairage (#9), elle chiffre ses Segments avec la clé publique du serveur auquel elle est appairée, en debug comme en release.

## Lancer un serveur de dev avec cette clé

Le serveur garde sa clé privée dans sa base, `acar.db`, dans son dossier de données (ADR 0003 du serveur). Après un premier démarrage, qui crée la base et une clé, remplacer celle-ci, serveur arrêté :

```sh
sqlite3 <dossier de données>/acar.db \
  "UPDATE settings SET value = X'$(cat tools/dev-key/development-private-key.hex)' WHERE name = 'hpke_private_key'"
```

Au redémarrage, l'empreinte de clé affichée en bas de la page **Appareils** change. Les téléphones appairés avant doivent être appairés à nouveau.
