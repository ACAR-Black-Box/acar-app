# Trafic en clair et autorités utilisateur acceptés : le transport ne protège que le Jeton d'envoi

L'app autorise le HTTP simple pour toutes ses connexions et fait confiance, en HTTPS, aux autorités de certification ajoutées par l'utilisateur en plus de celles du système. Le serveur peut être joint en HTTP par IP et port, typiquement à travers un tunnel comme Tailscale (ADR 0001 du serveur), et son adresse n'est connue qu'à l'exécution, en lisant le Lien d'appairage : Android ne sait pas autoriser le clair pour une adresse découverte ainsi, puisque `network_security_config` est figé à la compilation. Nous avons écarté une liste fixe de domaines autorisés, impossible ici, et un client qui contournerait la politique réseau d'Android, plus opaque que l'autorisation déclarée. Ce que le transport protège est limité : les Segments sont chiffrés pour le serveur avant de partir (ADR 0002), et la clé publique du serveur arrive par le Lien d'appairage, pas par le réseau. Un intermédiaire ne peut donc voler que le Jeton d'envoi, qui ne permet que d'envoyer.

## Conséquences

- `cleartextTrafficPermitted="true"` dans la configuration de base ; le seul interlocuteur réseau de l'app est le serveur appairé.
- Les autorités ajoutées par l'utilisateur sont acceptées : un Hébergeur avec sa propre autorité de certification n'a rien de plus à faire, au prix d'un intermédiaire d'entreprise possible, qui ne gagne que le Jeton d'envoi.
- L'app ne prévient pas quand le serveur est en HTTP : ce choix revient à l'Hébergeur.
- Revenir sur ce choix couperait les Hébergeurs qui servent en HTTP derrière un tunnel.
