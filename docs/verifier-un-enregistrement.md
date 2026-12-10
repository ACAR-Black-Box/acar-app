# Vérifier un Enregistrement réel

Un build **debug** chiffre ses Segments avec la clé de développement, dont la clé privée est dans `tools/dev-key/`. Ce qui suit permet d'ouvrir un Enregistrement filmé sur un vrai téléphone. Il faut `adb` et `ffmpeg`.

1. Installer le build debug, filmer, arrêter.
2. Récupérer le dossier des Enregistrements (stockage privé, lisible seulement par un build debug) :

   ```sh
   adb exec-out run-as io.github.acar_black_box.app tar c files/recordings | tar x
   ```

3. Vérifier et recoller :

   ```sh
   ./gradlew verifySegments -Psegments=files/recordings
   ```

   Pour chaque Enregistrement, la tâche vérifie la fin (terminé ou interrompu, nombre de Segments), la numérotation sans trou, le SHA-256 de chaque fichier et son en-tête, déchiffre chaque Segment, puis écrit dans `files/recordings-verified/` les Segments en clair et l'Enregistrement recollé en un MP4. Elle échoue au moindre écart.

## À vérifier à la main avant de fermer #8

- Filmer 1 minute, la recoller : elle se lit sans décalage entre le son et l'image.
- Filmer écran éteint, puis après avoir fermé l'app depuis les applis récentes : l'Enregistrement continue.
- Tuer l'app en plein Enregistrement (`adb shell am kill` ne suffit pas pour un service au premier plan : `adb shell am force-stop io.github.acar_black_box.app`) : au plus 2 secondes perdues, et l'Enregistrement apparaît **interrompu** une fois l'app relancée.
- Démarrer téléphone à l'horizontale : la vidéo recollée est à l'horizontale.
