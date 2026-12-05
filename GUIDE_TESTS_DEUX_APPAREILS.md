# Guide de test sur deux appareils (RMI Banque)

Ce document décrit la procédure pour déployer, vérifier et mesurer le projet **Banque RMI** entre deux machines distinctes sur un même réseau local.

## 1. Architecture du test et jeu de données initial

Les tests répartissent les rôles entre deux machines :

- **Appareil A (Serveur)** : exécute `com.banque.server.ServeurRMI`. Il démarre le registre RMI chiffré (TLS) sur le port TCP `1099`, publie le service sous le nom `BanqueService` et exporte l'objet distant `BanqueServiceImpl` sur le port TCP fixe `1100` (TLS), avec le filtre `ObjectInputFilter` actif.
- **Appareil B (Client)** : exécute `com.banque.client.BanqueGUI` pour les vérifications fonctionnelles et `com.banque.client.BenchmarkClient` pour les mesures de latence et de débit sur le réseau.

Au démarrage du serveur, `BanqueServiceImpl` initialise trois comptes en mémoire :

| Numéro de compte | Titulaire | Solde initial |
| :--- | :--- | :--- |
| `CPT-001` | Kouassi Jean | `500 000 FCFA` |
| `CPT-002` | Touré Aminata | `250 000 FCFA` |
| `CPT-003` | Koné Ibrahim | `100 000 FCFA` |

Et quatre profils d'authentification dans `GestionnaireAuth` :

| Identifiant | Mot de passe | Rôle | Comptes autorisés |
| :--- | :--- | :--- | :--- |
| `conseiller` | `banque2026` | `CONSEILLER` | `CPT-001`, `CPT-002`, `CPT-003` |
| `jean` | `jean123` | `CLIENT` | `CPT-001` |
| `aminata` | `aminata123` | `CLIENT` | `CPT-002` |
| `ibrahim` | `ibrahim123` | `CLIENT` | `CPT-003` |

## 2. Prérequis sur les deux appareils

1. **Java (JDK 11 ou supérieur)** : le projet a été compilé et testé avec OpenJDK 21. Utilisez de préférence la même version majeure de JDK sur les deux machines. Vérifiez avec :
   ```bash
   java -version
   javac -version
   ```
2. **Réseau local commun** : les deux appareils doivent être connectés au même réseau local (même box Wi-Fi, même switch Ethernet ou même partage de connexion smartphone).

> **Remarque sur les réseaux Wi-Fi publics ou universitaires** : ces réseaux activent souvent l'isolation des clients (AP isolation), ce qui bloque toute communication directe entre deux postes. Si le `ping` échoue entre les deux appareils, passez les deux machines sur un partage de connexion mobile.

## 3. Récupérer, se placer dans le projet et compiler (Appareil A et Appareil B)

Clonez le dépôt (ou copiez le dossier du projet) sur chacune des deux machines, puis placez votre terminal **à la racine du dossier `Banque-rmi`** (celui qui contient le dossier `src`) :

```bash
git clone https://github.com/Desire-Tape/Banque-rmi.git
cd Banque-rmi
```

Si le projet est déjà présent sur la machine, placez-vous dans son répertoire avant de compiler ou de lancer Java :

- **Windows (PowerShell)** : `cd C:\Users\<NOM_UTILISATEUR>\Banque-rmi` ou `cd C:\Users\<NOM_UTILISATEUR>\IdeaProjects\Banque-rmi`
- **Linux / macOS (Bash)** : `cd ~/Banque-rmi`

Vérifiez avec `dir` (Windows) ou `ls` (Linux/macOS) que `src` et `security` (`serveur-keystore.p12`, `client-truststore.p12`) sont bien visibles dans le répertoire courant. Toutes les commandes `javac` et `java -cp out ...` de ce guide s'exécutent depuis cette racine pour que les magasins TLS soient trouvés automatiquement.

Compilez toutes les sources Java dans le répertoire `out/` :

- **Sur Windows (PowerShell)** :
  ```powershell
  New-Item -ItemType Directory -Force -Path out | Out-Null
  $files = Get-ChildItem -Recurse src -Filter *.java | ForEach-Object { $_.FullName }
  javac -encoding UTF-8 -d out $files
  ```

- **Sur Linux / macOS (Bash)** :
  ```bash
  mkdir -p out
  javac -encoding UTF-8 -d out $(find src -name "*.java")
  ```

## 4. Identifier l'adresse IP et configurer le pare-feu (Appareil A)

### Trouver l'adresse IP locale de l'Appareil A (`<IP_SERVEUR>`)

Notez l'adresse IPv4 locale de l'interface active (par exemple `192.168.1.20`) :

- **Windows** : `ipconfig` (ligne `Adresse IPv4` sous la carte Wi-Fi ou Ethernet active).
- **Linux** : `ip -4 addr` ou `hostname -I`.
- **macOS** : `ipconfig getifaddr en0`.

### Autoriser le trafic entrant sur l'Appareil A

`ServeurRMI` écoute sur deux ports TCP fixes en TLS : le port `1099` pour le registre RMI et le port `1100` pour le service `BanqueServiceImpl`. Il n'y a plus de port éphémère aléatoire à ouvrir.

- **Sur Windows** :
  1. Vérifiez que le réseau connecté est en profil **Privé** (Paramètres > Réseau et Internet > Propriétés du réseau).
  2. Au premier lancement de Java en mode serveur, acceptez la fenêtre du Pare-feu Windows Defender pour les réseaux privés.
  3. Pour autoriser explicitement les ports `1099` et `1100` ainsi que le `ping` entrant sur le profil Privé en PowerShell (administrateur) :
     ```powershell
     New-NetFirewallRule -DisplayName "RMI Banque TLS (1099-1100)" -Direction Inbound -Protocol TCP -LocalPort 1099,1100 -Action Allow -Profile Private
     Enable-NetFirewallRule -DisplayName "Partage de fichiers et d’imprimantes (Demande d’écho - Trafic entrant ICMPv4)"
     ```
     (Vous pouvez aussi autoriser `java.exe` sur le profil Privé ou suspendre temporairement le pare-feu sur le profil Privé pendant la séance de test.)

- **Sur Linux (`ufw`) / macOS** :
  Autorisez les ports TCP `1099` et `1100` depuis le sous-réseau local (par exemple `sudo ufw allow from 192.168.1.0/24 to any port 1099,1100 proto tcp` sous Ubuntu) ou autorisez l'exécutable Java dans le pare-feu applicatif macOS. Pensez à rétablir les règles initiales après la séance de test.

## 5. Démarrer le serveur RMI sur l'Appareil A

Depuis la racine du projet `Banque-rmi`, lancez `ServeurRMI` en précisant obligatoirement la propriété `"-Djava.rmi.server.hostname=<IP_SERVEUR>"` avec l'adresse IP locale de l'Appareil A :

```powershell
java "-Djava.rmi.server.hostname=<IP_SERVEUR>" -cp out com.banque.server.ServeurRMI
```

Exemple avec `192.168.1.20` :

```powershell
java "-Djava.rmi.server.hostname=192.168.1.20" -cp out com.banque.server.ServeurRMI
```

> **Note PowerShell :** gardez les guillemets autour de `"-Djava.rmi.server.hostname=..."`. Sans guillemets, PowerShell découpe l'argument au niveau du premier point et `java` échoue avec `ClassNotFoundException: /rmi/server/hostname=...`.

**Pourquoi cette option est obligatoire :** sans `"-Djava.rmi.server.hostname=<IP_SERVEUR>"`, le stub RMI renvoyé au client peut contenir `127.0.0.1` ou un nom d'hôte local non résolvable. Le `lookup` sur le port `1099` réussit, puis la vérification de liaison dans `ClientBanque.verifierLiaison` échoue depuis l'Appareil B.

Sortie console attendue :

```text
==========================================================
 Serveur RMI Banque sécurisé démarré avec succès !
 Registre TLS : 1099 | Service TLS : 1100
 Service : BanqueService | Filtre ObjectInputFilter actif
 Comptes initiaux : CPT-001, CPT-002, CPT-003
 Profils auth : conseiller, jean, aminata, ibrahim
==========================================================
```

Laissez ce terminal ouvert pendant toute la durée des tests.

## 6. Vérifier la connectivité réseau depuis l'Appareil B

Avant de lancer l'application cliente, vérifiez depuis n'importe quel dossier que l'Appareil B joint bien l'Appareil A :

1. **Test ICMP (`ping`)** :
   ```bash
   ping <IP_SERVEUR>
   ```
2. **Test TCP sur les ports `1099` et `1100`** :
   - Windows (PowerShell) :
     ```powershell
     Test-NetConnection -ComputerName <IP_SERVEUR> -Port 1099
     Test-NetConnection -ComputerName <IP_SERVEUR> -Port 1100
     ```
     Attendez `TcpTestSucceeded : True` pour les deux ports.
   - Linux / macOS :
     ```bash
     nc -zv <IP_SERVEUR> 1099 1100
     ```

> **Si le ping passe dans un seul sens (A → B passe, mais B → A échoue) :** le réseau entre les machines fonctionne (il n'y a pas d'isolation Wi-Fi). Seul le pare-feu de l'appareil qui ne répond pas bloque l'ICMP entrant (souvent un réseau Windows en profil **Public**). Si l'appareil qui ne répond pas est le serveur (A), passez son réseau en **Privé** et autorisez `java.exe` et ICMPv4 (étape 4), sinon le port `1099` sera bloqué aussi. Si seul le client (B) ne répond pas au ping, les appels RMI peuvent quand même fonctionner dès lors que `Test-NetConnection -Port 1099` depuis B vers A renvoie `True`.

## 7. Exécuter les tests fonctionnels avec l'interface graphique (Appareil B)

Depuis la racine du projet `Banque-rmi` sur l'Appareil B, lancez `BanqueGUI` en passant l'adresse IP du serveur et le port `1099` en arguments :

```powershell
java -cp out com.banque.client.BanqueGUI <IP_SERVEUR> 1099
```

Dans la fenêtre :
1. Vérifiez les champs `Hôte` (`<IP_SERVEUR>`) et `Port` (`1099`).
2. Testez d'abord l'authentification et le contrôle d'accès avec le profil `jean` (`jean123`), puis reconnectez-vous avec `conseiller` (`banque2026`).
3. Vérifiez que le voyant passe au vert avec l'état **TLS actif — ...**.

Exécutez ensuite la grille de tests ci-dessous dans l'ordre :

| N° | Scénario | Action sur l'Appareil B | Résultat attendu |
| :--- | :--- | :--- | :--- |
| 0a | Authentification refusée | Saisir `jean` et un mauvais mot de passe, cliquer sur **Se connecter** | Message « Identifiant ou mot de passe incorrect. » ; client reste déconnecté |
| 0b | Contrôle d'accès par compte | Se connecter avec `jean` (`jean123`), consulter `CPT-001`, puis tenter de consulter `CPT-002` | `CPT-001` affiche `500 000 FCFA` ; `CPT-002` renvoie « Accès refusé : le compte CPT-002 n'appartient pas à l'utilisateur « jean » » |
| 0c | Reconnexion conseiller | Cliquer sur **Se déconnecter**, choisir le profil `conseiller` (`banque2026`), cliquer sur **Se connecter** | Voyant **TLS actif — conseiller (Tous les comptes)** |
| 1 | Consultation initiale (`consulterSolde`) | Consulter `CPT-001`, `CPT-002`, `CPT-003` | `500 000 FCFA`, `250 000 FCFA`, `100 000 FCFA` |
| 2 | Dépôt (`deposer`) | Sélectionner `CPT-001`, saisir `50000`, cliquer sur **Déposer** | Solde affiché : `550 000 FCFA` ; ligne `Dépôt` ajoutée dans l'historique |
| 3 | Retrait (`retirer`) | Sur `CPT-001`, saisir `20000`, cliquer sur **Retirer** | Solde affiché : `530 000 FCFA` ; ligne `Retrait` ajoutée dans l'historique |
| 4 | Virement (`virer`) | Depuis `CPT-001` vers `CPT-002`, saisir `30000`, cliquer sur **Effectuer le virement** | `CPT-001` passe à `500 000 FCFA` (`Virement émis`) ; `CPT-002` passe à `280 000 FCFA` (`Virement reçu`) |
| 5 | Historique (`listerHistorique`) | Sélectionner `CPT-001` puis `CPT-002` et cliquer sur **Actualiser l'historique** | Les opérations, montants, dates et identifiants `TX-xxxx` correspondent aux actions effectuées |
| 6 | Erreur : solde insuffisant | Sur `CPT-003`, tenter de retirer `999999` | Message d'erreur métier affiché ; solde de `CPT-003` inchangé (`100 000 FCFA`) ; client toujours connecté |
| 7 | Erreur : montant invalide | Tenter un dépôt de `0` ou `-100` | Message d'erreur métier affiché ; client toujours connecté |
| 8 | Erreur : virement sur le même compte | Tenter un virement de `CPT-001` vers `CPT-001` | Message d'erreur métier affiché ; client toujours connecté |
| 9 | Erreur : compte inexistant | Saisir `CPT-999` dans le champ compte et consulter le solde | Message d'erreur métier (« Compte introuvable ») ; client toujours connecté |
| 10 | Accès concurrent multi-clients | Ouvrir un second `BanqueGUI` (sur A vers `localhost` ou une deuxième fenêtre sur B vers `<IP_SERVEUR>`), déposer `10000` sur `CPT-003` depuis un client, consulter `CPT-003` depuis l'autre | Le nouveau solde (`110 000 FCFA`) et la transaction apparaissent sur l'autre client |
| 11 | Coupure et reprise du serveur | Arrêter `ServeurRMI` sur A (`Ctrl+C`), consulter un compte sur B, redémarrer `ServeurRMI` sur A, puis cliquer sur **Se connecter** sur B | Lors de la coupure, B affiche une erreur réseau et repasse à **Déconnecté**. Après redémarrage de A, B se reconnecte avec les soldes initiaux |

## 8. Exécuter le benchmark réseau (Appareil B)

`BenchmarkClient` mesure le temps moyen, la médiane, le min, le 95e percentile (P95), le max, l'écart-type et le débit (appels/s) sur les 5 opérations RMI.

### Protocole à suivre

1. **Redémarrez `ServeurRMI` sur l'Appareil A** (depuis la racine `Banque-rmi`) juste avant de lancer le benchmark :
   ```powershell
   java "-Djava.rmi.server.hostname=<IP_SERVEUR>" -cp out com.banque.server.ServeurRMI
   ```
   Ce redémarrage garantit le jeu de données initial et un historique de référence exact de 20 transactions sur `CPT-003`.

2. **Lancez `BenchmarkClient` sur l'Appareil B** (depuis la racine `Banque-rmi`) :
   ```powershell
   java -cp out com.banque.client.BenchmarkClient <IP_SERVEUR> 1099 1000 distant
   ```

Le client se connecte en TLS avec le profil `conseiller` (`banque2026`) par défaut (modifiable via deux arguments supplémentaires `[identifiant] [motDePasse]`) puis effectue automatiquement :
- 20 dépôts de `1 FCFA` sur `CPT-003` pour préparer l'historique de référence ;
- 100 appels d'échauffement non mesurés sur `consulterSolde` (chargement des classes, JIT, connexion) ;
- 1 000 appels mesurés avec `System.nanoTime()` pour chacune des 5 opérations (`consulterSolde`, `deposer`, `retirer`, `virer`, `listerHistorique`).

Les résultats s'affichent dans la console et sont enregistrés dans le fichier `resultats-rmi-distant.csv` (UTF-8 avec BOM, séparateur `;`, décimale `,`, ouvrable directement dans Excel).

Pour comparer avec une exécution sur la même machine, redémarrez le serveur sur une seule machine et lancez :

```powershell
java -cp out com.banque.client.BenchmarkClient localhost 1099 1000 local
```

Ce second test produit `resultats-rmi-local.csv`.

## 9. Dépannage des problèmes fréquents

| Symptôme / Erreur | Cause probable | Correctif |
| :--- | :--- | :--- |
| `ClassNotFoundException: /rmi/server/hostname=...` au lancement du serveur | Dans PowerShell, `-Djava.rmi.server.hostname=...` n'a pas été mis entre guillemets | Encadrer l'option avec des guillemets : `java "-Djava.rmi.server.hostname=<IP_SERVEUR>" -cp out com.banque.server.ServeurRMI` |
| `ClassNotFoundException: com.banque...` au lancement | Commande lancée depuis le mauvais dossier (`out/` introuvable) | Se placer à la racine `Banque-rmi` (là où `src` et `out` se trouvent) avant d'exécuter `java -cp out ...` |
| Le `ping` passe de A vers B, mais échoue de B vers A | Pare-feu de la machine cible (A) en profil Public ou bloquant l'ICMP entrant | Passer le réseau de la machine cible en profil **Privé** et autoriser ICMPv4 et `java.exe` (étape 4), puis vérifier avec `Test-NetConnection -Port 1099` |
| `Test-NetConnection` échoue ou `ping` ne répond dans aucun sens | Mauvaise IP, appareils sur deux réseaux distincts, isolation Wi-Fi (AP isolation) ou pare-feu Windows bloquant | Vérifier l'IPv4 de l'Appareil A, passer le réseau Windows en profil **Privé**, ou utiliser un partage de connexion smartphone |
| `Fichier de sécurité introuvable : security/...` ou `SSLException` | Commande lancée hors de la racine `Banque-rmi`, dossier `security/` absent, ou un client non TLS tente de joindre le serveur | Se placer à la racine `Banque-rmi` contenant `security/serveur-keystore.p12` et `security/client-truststore.p12`, et utiliser le même dossier `security/` sur les deux machines |
| `Test-NetConnection 1099` réussit, mais clic sur **Se connecter** échoue (`Connexion refusée` ou `Délai dépassé`) | Oubli de `"-Djava.rmi.server.hostname=<IP_SERVEUR>"` au démarrage du serveur, ou port `1100` bloqué par le pare-feu sur l'Appareil A | Relancer `ServeurRMI` avec `"-Djava.rmi.server.hostname=<IP_SERVEUR>"` et vérifier que les ports `1099` et `1100` sont ouverts |
| `NotBoundException` / service non enregistré | Mauvais port saisi ou `ServeurRMI` non démarré | Vérifier que `ServeurRMI` tourne bien sur le port `1099` |
| `NoSuchObjectException` | Le serveur a été redémarré entre deux appels côté client | Cliquer de nouveau sur **Se connecter** dans `BanqueGUI` |
| `UnsupportedClassVersionError` | Le code a été compilé avec un JDK plus récent que le JRE de la machine qui l'exécute | Recompiler directement sur chaque appareil, ou compiler avec `javac --release 17` si les JDK diffèrent |

## 10. Récapitulatif rapide des commandes

*(À exécuter depuis la racine du projet `Banque-rmi` sur chaque appareil.)*

**Appareil A (`<IP_SERVEUR>`)** :
```powershell
java "-Djava.rmi.server.hostname=<IP_SERVEUR>" -cp out com.banque.server.ServeurRMI
```

**Appareil B (Interface graphique)** :
```powershell
java -cp out com.banque.client.BanqueGUI <IP_SERVEUR> 1099
```

**Appareil B (Benchmark réseau après redémarrage du serveur sur A)** :
```powershell
java -cp out com.banque.client.BenchmarkClient <IP_SERVEUR> 1099 1000 distant
```
