# Un Appareil révoqué se désappaire et efface ses Segments en attente

Quand le serveur appairé répond `device_revoked`, l'app arrête l'Enregistrement en cours, efface les Segments en attente, oublie l'Appairage et revient à l'écran d'appairage en le disant. Ces Segments sont chiffrés pour ce seul serveur (ADR 0002) et le Jeton d'envoi est mort pour toujours : personne ne pourra plus jamais les envoyer, et les garder ne ferait qu'occuper la place d'un nouvel Appairage. Nous avons écarté l'arrêt des envois avec Segments gardés, en attendant que l'utilisateur confirme : cela demande un écran de plus pour un cas où la seule issue reste d'effacer.

## Conséquences

- Le transport ne protège que le Jeton d'envoi (ADR 0003) : en HTTP simple, un intermédiaire peut forger un `device_revoked` et faire effacer des Segments en attente. C'est accepté, parce qu'un Hébergeur qui sert en clair le fait à travers un tunnel, où il n'y a pas d'intermédiaire.
- Seul `device_revoked` déclenche l'effacement. `unauthorized` (le serveur ne connaît pas ce Jeton, par exemple après la perte de sa base) garde tout et réessaie plus tard.
- Revenir sur ce choix, c'est garder des Segments que rien ne pourra plus envoyer, et donc décider aussi quand les effacer.
