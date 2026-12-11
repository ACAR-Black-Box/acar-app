# Vérifier un Enregistrement réel

Un téléphone chiffre ses Segments avec la clé publique du serveur auquel il est appairé ; seule la clé privée de ce serveur les ouvre. Ce qui suit permet d'ouvrir un Enregistrement filmé sur un vrai téléphone, appairé avec un serveur de dev. Il faut `adb`, `sqlite3` et `ffmpeg`.

1. Lancer un serveur de dev et en appairer le build **debug** de l'app (QR code de la page **Appareils**, ou lien `acar://pair` ouvert sur le téléphone). Pour garder la même clé d'une fois sur l'autre, voir `tools/dev-key/README.md`.
2. Filmer, arrêter.
3. Récupérer le dossier des Enregistrements (stockage privé, lisible seulement par un build debug) :

   ```sh
   adb exec-out run-as io.github.acar_black_box.app tar c files/recordings | tar x
   ```

4. Extraire la clé privée du serveur de sa base, en hexadécimal (ou prendre `tools/dev-key/development-private-key.hex` si le serveur a reçu cette clé) :

   ```sh
   sqlite3 <dossier de données>/acar.db \
     "SELECT hex(value) FROM settings WHERE name = 'hpke_private_key'" > server-key.hex
   ```

5. Vérifier et recoller :

   ```sh
   ./gradlew verifySegments -Psegments=files/recordings -Pkey=server-key.hex
   ```

   Pour chaque Enregistrement, la tâche vérifie la fin (terminé ou interrompu, nombre de Segments), la numérotation sans trou, le SHA-256 de chaque fichier et son en-tête, déchiffre chaque Segment, puis écrit dans `files/recordings-verified/` les Segments en clair et l'Enregistrement recollé en un MP4. Elle échoue au moindre écart.

La clé privée du serveur ouvre tous les Segments de tous ses Appareils : ne la sortir que d'un serveur de dev, et effacer `server-key.hex` après usage.

## À vérifier à la main

- Filmer 1 minute, la recoller : elle se lit sans décalage entre le son et l'image.
- Filmer écran éteint, puis après avoir fermé l'app depuis les applis récentes : l'Enregistrement continue.
- Tuer l'app en plein Enregistrement (`adb shell am kill` ne suffit pas pour un service au premier plan : `adb shell am force-stop io.github.acar_black_box.app`) : au plus 2 secondes perdues, et l'Enregistrement apparaît **interrompu** une fois l'app relancée.
- Démarrer téléphone à l'horizontale : la vidéo recollée est à l'horizontale.

## Mode Audio (#11), à vérifier à la main

- Choisir Audio : le témoin de la caméra s'éteint ; pendant l'Enregistrement, seul celui du micro s'allume.
- Enregistrer en Audio quelques minutes en poche, écran éteint, puis vérifier sur le serveur (ou avec `verifySegments`) que l'Enregistrement s'écoute d'un bout à l'autre.
- En poche, l'écran s'éteint dès que le capteur de proximité est couvert et ne réagit pas aux appuis ; sorti, il revient.
- Pendant un Enregistrement Audio, ouvrir une autre app qui utilise la caméra : l'Enregistrement continue.
- Couper le réseau en Audio, le rétablir : le retard part.
- Fermer l'app depuis les apps récentes en Audio : l'Enregistrement continue.
- Relancer l'app : elle s'ouvre en Audio, sans allumer la caméra.
- Couper les notifications dans les réglages Android, relancer : l'explication de l'Audio s'affiche ; « Annuler » repasse en Vidéo.

## Appairage (#9), à vérifier à la main

- Scanner le QR code de la page **Appareils** avec la vraie caméra (CameraX et ZXing) : l'écran de confirmation montre l'adresse complète.
- Ouvrir le lien `acar://pair` depuis le navigateur du téléphone, app fermée puis app ouverte (et pendant un Enregistrement : il continue, et l'app dit qu'elle est déjà appairée).
- S'appairer avec un serveur en HTTP simple, par IP et port (par exemple à travers Tailscale).
- Clé du Keystore : l'Appairage survit au redémarrage du téléphone, et reste lisible téléphone verrouillé (`adb shell dumpsys` ou, plus tard, l'envoi #10).
- `adb logcat` pendant tout l'appairage : l'adresse du serveur n'y apparaît jamais.
