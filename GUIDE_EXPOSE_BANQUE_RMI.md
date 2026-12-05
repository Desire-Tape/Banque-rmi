# Support d'exposé : Application bancaire Java RMI (Cas pratique 2)

Ce document sert de fil conducteur pour présenter le volet **Java RMI** du cas pratique *Modernisation d'une application bancaire : RMI ou gRPC ?*. Il relie l'énoncé au code du projet `Banque-rmi`, détaille chaque fichier avec ses numéros de lignes et fournit le scénario complet de démonstration pour la soutenance.

## 1. Contexte du cas pratique et architecture du projet

### Rappel de l'énoncé et correspondance avec le projet

Une banque coopérative souhaite moderniser son application de gestion de comptes en comparant Java RMI et gRPC. Le dépôt `Banque-rmi` couvre la partie Java RMI, la sécurisation des échanges et le protocole de mesure :

| Exigence du cas pratique | Traduction dans `Banque-rmi` | Fichiers concernés |
| :--- | :--- | :--- |
| 1. Définir 5 opérations (`consulterSolde`, `deposer`, `retirer`, `virer`, `listerHistorique`) | Contrat distant et implémentation thread-safe sur 3 comptes en mémoire | `BanqueService.java`, `BanqueServiceImpl.java`, `Compte.java`, `Transaction.java` |
| 2. Version RMI : interface distante, export, `rmiregistry`, exceptions réseau et sécurité | Registre et service TLS sur ports fixes `1099` et `1100`, authentification HMAC-SHA256, filtre `ObjectInputFilter` | `ServeurRMI.java`, `SecuriteRMI.java`, `GestionnaireAuth.java`, `SessionAuth.java`, `ClientBanque.java`, `BanqueClientException.java` |
| 3. Version gRPC (contrats `.proto`, streaming de l'historique) | Réalisée par le binôme gRPC avec le même jeu de données (`CPT-001`, `CPT-002`, `CPT-003`) | Jeu de données standardisé dans `BanqueServiceImpl.java` |
| 4. Temps moyen de 1 000 appels (local puis deux machines) | Protocole identique en TLS : préparation `CPT-003`, 100 appels d'échauffement, `N` appels chronométrés par `System.nanoTime()` | `PanneauPerformance.java`, `BenchmarkClient.java`, `GUIDE_TESTS_DEUX_APPAREILS.md` |
| 5. Recommandation (facilité, interopérabilité, performance, maintenance) | Éléments factuels issus de l'implémentation RMI sécurisée et des mesures | Section 6 de ce document |

### Arborescence des sources et magasins TLS

```text
security/
├── serveur-keystore.p12                       (clé privée et certificat du serveur TLS)
└── client-truststore.p12                      (certificat public accepté par les clients)

src/
├── Main.java                                  (modèle IntelliJ par défaut, non utilisé par l'application)
└── com/banque/
    ├── model/
    │   ├── Transaction.java                   (entité sérialisable d'une écriture comptable)
    │   ├── Compte.java                        (entité sérialisable d'un compte et son historique)
    │   └── SessionAuth.java                   (jeton signé, rôle et comptes autorisés)
    ├── rmi/
    │   └── BanqueService.java                 (interface distante RMI : auth + 5 opérations)
    ├── security/
    │   ├── SecuriteRMI.java                   (TLSv1.3/TLSv1.2, timeouts TCP et ObjectInputFilter)
    │   └── GestionnaireAuth.java              (SHA-256 + sel, jetons HMAC-SHA256, contrôle d'accès)
    ├── server/
    │   ├── BanqueServiceImpl.java             (logique métier, verrous par compte, port fixe 1100)
    │   └── ServeurRMI.java                    (démarrage du registre TLS port 1099 et publication)
    └── client/
        ├── BanqueClientException.java         (distinction erreur METIER vs RESEAU)
        ├── ClientBanque.java                  (façade client TLS, auth, gestion des exceptions)
        ├── BanqueGUI.java                     (interface Swing à deux onglets, profils de démo)
        ├── PanneauPerformance.java            (onglet de test en direct et export CSV)
        └── BenchmarkClient.java               (client de benchmark en ligne de commande)
```

### Flux d'un appel distant sécurisé

```text
BanqueGUI / PanneauPerformance / BenchmarkClient
        │
        ▼
  ClientBanque  ──(lookup TLS port 1099)──▶  ServeurRMI (LocateRegistry + SslRMIServerSocketFactory)
        │                                            │
        │                                     renvoie le stub RMI TLS (port 1100)
        ▼
   Stub RMI  ════(TLS 1.3 + ObjectInputFilter + jeton HMAC)════▶  BanqueServiceImpl
                                                                        │
                                                           GestionnaireAuth + Compte + Transaction
```

---

## 2. Explication détaillée fichier par fichier

### 2.1 `src/com/banque/model/Transaction.java` (34 lignes)

**Rôle :** modélise une opération enregistrée sur un compte.

**Extrait clé (lignes 7-22) :**
```java
public class Transaction implements Serializable {
    private static final long serialVersionUID = 1L;

    private final String id;
    private final String type; // DEPOT, RETRAIT, VIREMENT_EMIS, VIREMENT_RECU
    private final double montant;
    private final String dateHeure;
    private final String details;

    public Transaction(String id, String type, double montant, String details) {
        this.id = id;
        this.type = type;
        this.montant = montant;
        this.dateHeure = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"));
        this.details = details;
    }
```

**Points à retenir pour l'exposé :**
- `implements Serializable` et `serialVersionUID = 1L` (lignes 7-8) : en RMI, un objet métier non distant renvoyé par le serveur passe par valeur.
- Les quatre types (`DEPOT`, `RETRAIT`, `VIREMENT_EMIS`, `VIREMENT_RECU`, ligne 11) permettent au client de distinguer crédits et débits dans le tableau d'historique.

---

### 2.2 `src/com/banque/model/Compte.java` (31 lignes)

**Rôle :** représente un compte bancaire avec son titulaire, son solde et la liste de ses transactions.

**Extrait clé (lignes 7-26) :**
```java
public class Compte implements Serializable {
    private static final long serialVersionUID = 1L;
    ...
    public List<Transaction> getHistorique() { return new ArrayList<>(historique); }
```

**Points à retenir pour l'exposé :**
- `getHistorique()` retourne `new ArrayList<>(historique)` (ligne 26) : cette copie défensive évite qu'un autre thread ne modifie la liste interne pendant qu'elle est sérialisée sur le réseau.

---

### 2.3 `src/com/banque/model/SessionAuth.java` (59 lignes)

**Rôle :** objet sérialisable retourné au client après authentification. Il contient le jeton signé, l'identité, le rôle (`CLIENT` ou `CONSEILLER`) et la liste des comptes autorisés.

**Extrait clé (lignes 50-58) :**
```java
    public boolean peutAcceder(String numeroCompte) {
        if ("CONSEILLER".equals(role)) {
            return true;
        }
        if (numeroCompte == null) {
            return false;
        }
        return comptesAutorises.contains(numeroCompte.trim().toUpperCase());
    }
```

---

### 2.4 `src/com/banque/rmi/BanqueService.java` (31 lignes)

**Rôle :** contrat distant partagé entre le serveur et tous les clients.

**Code complet (lignes 10-31) :**
```java
public interface BanqueService extends Remote {

    // 0. Authentification et gestion de session
    SessionAuth authentifier(String identifiant, String motDePasse) throws RemoteException;

    void deconnecter(String jeton) throws RemoteException;

    // 1. Consulter un solde
    double consulterSolde(String jeton, String numeroCompte) throws RemoteException;

    // 2. Déposer de l'argent
    double deposer(String jeton, String numeroCompte, double montant) throws RemoteException;

    // 3. Retirer de l'argent
    double retirer(String jeton, String numeroCompte, double montant) throws RemoteException;

    // 4. Virer entre deux comptes
    boolean virer(String jeton, String compteSource, String compteDestination, double montant) throws RemoteException;

    // 5. Lister l'historique des transactions
    List<Transaction> listerHistorique(String jeton, String numeroCompte) throws RemoteException;
}
```

**Points à retenir pour l'exposé :**
- Deux obligations RMI : l'interface étend `java.rmi.Remote` (ligne 10) et chaque méthode déclare `throws RemoteException`.
- Chaque opération bancaire exige le `jeton` de session délivré par `authentifier`.

---

### 2.5 `src/com/banque/security/SecuriteRMI.java` (186 lignes)

**Rôle :** centralise le chiffrement TLS/SSL, les délais TCP et le filtre de désérialisation Java (`ObjectInputFilter`).

**Extraits clés :**
- **Filtre de désérialisation en liste blanche (lignes 36-50 et 60-68) :**
  ```java
  public static final String FILTRE_RMI =
          "maxdepth=10;maxarray=10000;maxrefs=50000;maxbytes=2097152;"
                  + "com.banque.model.*;"
                  + "com.banque.rmi.*;"
                  + "com.banque.security.*;"
                  + "com.banque.client.BanqueClientException;"
                  + "java.lang.*;"
                  + "java.lang.reflect.Proxy;"
                  + "jdk.proxy1.*;jdk.proxy2.*;jdk.proxy3.*;jdk.proxy4.*;"
                  + "java.util.ArrayList;"
                  + "java.util.Collections$*;"
                  + "java.io.IOException;"
                  + "java.net.*;"
                  + "java.rmi.**;"
                  + "javax.rmi.ssl.*;"
                  + "sun.rmi.**;"
                  + "!*";
  ```
- **Contextes TLS et fabriques de sockets (lignes 76-127 et 160-185) :** charge `security/serveur-keystore.p12` et `security/client-truststore.p12` dans un `SSLContext` (`TLSv1.3` / `TLSv1.2`). `FabriqueClientTls` étend `SslRMIClientSocketFactory` et applique les délais de connexion (`5 000 ms`) et de réponse (`15 000 ms`) sur chaque socket avant `startHandshake()`.

---

### 2.6 `src/com/banque/security/GestionnaireAuth.java` (182 lignes)

**Rôle :** gère les profils utilisateurs, la signature des jetons et le contrôle d'accès par compte sur le serveur.

**Extraits clés :**
- **Profils initialisés avec sel individuel et empreinte SHA-256 (lignes 49-56) :**
  - `conseiller` (`banque2026`, rôle `CONSEILLER`, comptes `CPT-001`, `CPT-002`, `CPT-003`)
  - `jean` (`jean123`, rôle `CLIENT`, compte `CPT-001`)
  - `aminata` (`aminata123`, rôle `CLIENT`, compte `CPT-002`)
  - `ibrahim` (`ibrahim123`, rôle `CLIENT`, compte `CPT-003`)
- **Authentification et jeton HMAC-SHA256 (lignes 68-92) :** vérifie le mot de passe en temps constant (`MessageDigest.isEqual`), signe `<id>|<role>|<expiration>|<nonce>` avec une clé aléatoire `HmacSHA256` et enregistre le jeton dans `jetonsActifs`.
- **Contrôle d'accès par compte (lignes 104-118) :** `verifierAccesCompte(jeton, numeroCompte)` valide le jeton (présence, révocation, signature, expiration à 2 heures) puis refuse l'accès si un client tente d'opérer sur un compte qui ne lui appartient pas.

---

### 2.7 `src/com/banque/server/BanqueServiceImpl.java` (151 lignes)

**Rôle :** implémente les 5 opérations métier, exporte l'objet distant sur port fixe en TLS et protège les soldes en accès concurrent.

**Extraits clés :**
- **Exportation sur port fixe + TLS et jeu de données (lignes 24-31) :**
  ```java
  public BanqueServiceImpl(int portService, RMIClientSocketFactory csf, RMIServerSocketFactory ssf)
          throws RemoteException {
      super(portService, csf, ssf);
      // Jeu de données standardisé partagé avec le binôme gRPC
      comptes.put("CPT-001", new Compte("CPT-001", "Kouassi Jean", 500000.0));
      comptes.put("CPT-002", new Compte("CPT-002", "Touré Aminata", 250000.0));
      comptes.put("CPT-003", new Compte("CPT-003", "Koné Ibrahim", 100000.0));
  }
  ```
- **Contrôle d'accès avant chaque opération (lignes 65-145) :** `auth.verifierAccesCompte(...)` est appelé dès l'entrée de `consulterSolde`, `deposer`, `retirer`, `virer` (sur `compteSource`) et `listerHistorique`.
- **Virement sans interblocage (lignes 119-140) :** verrouillage ordonné des deux comptes (`compareTo`) et génération atomique des deux écritures `txId + "-E"` et `txId + "-R"`.

---

### 2.8 `src/com/banque/server/ServeurRMI.java` (44 lignes)

**Rôle :** point d'entrée du serveur.

**Extrait clé (lignes 11-31) :**
```java
public static final int PORT = 1099;
public static final int PORT_SERVICE = 1100;
public static final String NOM_SERVICE = "BanqueService";

public static void main(String[] args) {
    try {
        SecuriteRMI.initialiserServeur();
        RMIClientSocketFactory csf = SecuriteRMI.creerFabriqueClientTls();
        RMIServerSocketFactory ssf = SecuriteRMI.creerFabriqueServeurTls();

        Registry registry = LocateRegistry.createRegistry(PORT, csf, ssf);
        BanqueService service = new BanqueServiceImpl(PORT_SERVICE, csf, ssf);
        registry.rebind(NOM_SERVICE, service);
```

**Points à retenir pour l'exposé :**
- Le registre (`1099`) et le service (`1100`) utilisent tous deux TLS et des ports fixes.
- Sur deux machines distinctes, on ajoute `"-Djava.rmi.server.hostname=<IP_SERVEUR>"` afin que le stub contienne l'adresse IP réseau.

---

### 2.9 `src/com/banque/client/BanqueClientException.java` (25 lignes) et `ClientBanque.java` (180 lignes)

**Rôle :** `BanqueClientException` distingue `Type.METIER` et `Type.RESEAU`. `ClientBanque` encapsule le registre TLS, l'authentification et la traduction des exceptions.

**Extraits clés (`ClientBanque.java`) :**
- **Initialisation TLS client (lignes 35-37) :** `SecuriteRMI.initialiserClient();`
- **Connexion et authentification (lignes 59-78) :** `LocateRegistry.getRegistry(hote, port, SecuriteRMI.creerFabriqueClientTls())`, `lookup`, puis `stub.authentifier(identifiant, motDePasse)`.
- **Révocation de session (lignes 80-92) :** `deconnecter()` appelle `stub.deconnecter(s.getJeton())` avant de nettoyer `service` et `session`.
- **Traduction des pannes TLS/réseau (lignes 139-178) :** `ServerException` devient `Type.METIER` (mauvais mot de passe, accès refusé, solde insuffisant) ; `SSLException`, `ConnectException`, `SocketTimeoutException` ou `NoSuchObjectException` deviennent `Type.RESEAU` et invalident la session locale.

---

### 2.10 `src/com/banque/client/BanqueGUI.java` (721 lignes)

**Rôle :** interface graphique Swing pour piloter l'application en direct pendant la présentation.

**Extraits clés :**
- **Barre de connexion sécurisée sur deux lignes (lignes 180-209) :** `Hôte`, `Port`, sélecteur `Profil de démo` (qui préremplit `Identifiant` et `Mot de passe`), voyant `● Déconnecté (TLS)` / `● TLS actif — ...` et bouton `Se connecter`.
- **Deux onglets (lignes 161-164) :** `Opérations bancaires` et `Performance (temps moyen)`.
- **Exécution asynchrone et chronométrage (lignes 491-526) :** tous les appels RMI passent dans un `SwingWorker` (`executer`) et `releve` mesure la durée de l'opération affichée en barre de statut.

---

### 2.11 `src/com/banque/client/PanneauPerformance.java` (665 lignes) et `BenchmarkClient.java` (216 lignes)

**Rôle :** mesurent les performances de `N` appels RMI en TLS avec le même protocole.

**Extraits clés :**
- **`PanneauPerformance.java` (lignes 291-355) :** vérifie d'abord que la session courante a accès aux 3 comptes (`conseiller`), prépare `CPT-003` à 20 transactions, exécute 100 appels d'échauffement, puis chronomètre `N` appels par opération avec `System.nanoTime()`. L'écran se rafraîchit toutes les 50 ms hors de la mesure et un bouton **Exporter en CSV** enregistre le rapport pour Excel.
- **`BenchmarkClient.java` (lignes 111-162) :** version en ligne de commande (`java -cp out com.banque.client.BenchmarkClient [hote] [port] [nbAppels] [scenario] [identifiant] [motDePasse]`) se connectant en TLS avec `conseiller` / `banque2026` par défaut.

---

## 3. Scénario de démonstration pour l'exposé (pas à pas)

### Check-list 2 minutes avant de passer

1. Vérifier que le dossier `C:\Users\Jordan\IdeaProjects\Banque-rmi` contient `out/` et `security/` (`serveur-keystore.p12`, `client-truststore.p12`) :
   ```powershell
   cd C:\Users\Jordan\IdeaProjects\Banque-rmi
   $files = Get-ChildItem -Recurse src -Filter *.java | ForEach-Object { $_.FullName }
   javac -encoding UTF-8 -d out $files
   ```
2. Vérifier que les ports `1099` et `1100` sont libres (`Get-NetTCPConnection -LocalPort 1099,1100`).
3. Préparer deux terminaux côte à côte : Terminal 1 (Serveur) et Terminal 2 (Client).

### Étape 1 : Démarrage du serveur sécurisé et contrôle d'accès (1 min 30)

- **Terminal 1 (Serveur) :**
  ```powershell
  cd C:\Users\Jordan\IdeaProjects\Banque-rmi
  java -cp out com.banque.server.ServeurRMI
  ```
  *Commentaire oral :* montrer dans la console les deux ports fixes TLS (`1099` et `1100`), l'activation de `ObjectInputFilter`, les 3 comptes initiaux et les 4 profils utilisateurs.

- **Terminal 2 (Interface graphique) :**
  ```powershell
  cd C:\Users\Jordan\IdeaProjects\Banque-rmi
  java -cp out com.banque.client.BanqueGUI
  ```
  1. Saisir un mauvais mot de passe et cliquer sur **Se connecter** : le serveur refuse l'accès (`Identifiant ou mot de passe incorrect.`).
  2. Choisir le profil **jean — CPT-001** (`jean123`) et cliquer sur **Se connecter**. Le voyant indique `● TLS actif — jean (CPT-001)` et `500 000 FCFA` s'affiche.
  3. Dans **N° de compte**, sélectionner `CPT-002` et cliquer sur **Consulter le solde** : le serveur bloque l'accès (`Accès refusé : le compte CPT-002 n'appartient pas à l'utilisateur « jean »`).
  4. Cliquer sur **Se déconnecter**, sélectionner **conseiller — Tous les comptes** (`banque2026`) et cliquer sur **Se connecter**.

### Étape 2 : Démonstration des 5 opérations bancaires (1 min 30)

Dans l'onglet **Opérations bancaires** (connecté en `conseiller`) :
1. **Dépôt (`deposer`) :** sur `CPT-001`, saisir `50000`, cliquer sur **Déposer** (`550 000 FCFA`).
2. **Retrait (`retirer`) :** sur `CPT-001`, saisir `20000`, cliquer sur **Retirer** (`530 000 FCFA`).
3. **Virement (`virer`) :** de `CPT-001` vers `CPT-002`, saisir `30000`, cliquer sur **Effectuer le virement**. `CPT-001` revient à `500 000 FCFA` (`Virement émis`).
4. **Historique (`listerHistorique`) :** sélectionner `CPT-002` et cliquer sur **Actualiser l'historique** (`280 000 FCFA`, ligne `Virement reçu` portant le même préfixe `TX-xxxx`).

### Étape 3 : Erreur métier vs erreur réseau (1 min)

1. **Erreur métier :** sélectionner `CPT-003`, saisir `999999` et cliquer sur **Retirer** (« Solde insuffisant »). Le voyant reste vert (**TLS actif**).
2. **Erreur réseau :** dans le Terminal 1, arrêter le serveur avec `Ctrl+C`. Dans l'interface, cliquer sur **Consulter le solde** : message d'erreur réseau traduit et passage au voyant rouge (**Déconnecté (TLS)**).
3. **Reconnexion avant le benchmark :** relancer `java -cp out com.banque.server.ServeurRMI` dans le Terminal 1, puis cliquer sur **Se connecter** (profil `conseiller`). Le jeu de données repart à l'état initial.

### Étape 4 : Test en temps réel des 1 000 appels en TLS (1 min 30)

1. Ouvrir l'onglet **Performance (temps moyen)**, vérifier `1 000` appels par opération et cliquer sur **Lancer le test**.
2. Commenter la préparation (`CPT-003` à 20 transactions), les 100 appels d'échauffement, puis l'évolution en direct de la moyenne globale, des barres horizontales et du tableau détaillé (`Moyenne`, `Médiane`, `Min`, `P95`, `Max`, `Écart-type`, `Débit`).
3. À titre de repère, lors d'un test en local en TLS sur la machine de développement (`localhost:1099`, `1 000` appels par opération), la moyenne globale relevée était de `1,284 ms` sur `5 000` appels (`1,498 ms` pour `consulterSolde`, `1,378 ms` pour `deposer`, `0,927 ms` pour `retirer`, `0,965 ms` pour `virer`, `1,652 ms` pour `listerHistorique`). Les valeurs exactes varient selon le matériel et le réseau.
4. Cliquer sur **Exporter en CSV** pour montrer le fichier prêt pour Excel et la comparaison avec le binôme gRPC.

### Étape 5 : Variante sur deux appareils (si présentée ou expliquée)

- Sur la machine serveur (`<IP_SERVEUR>`) :
  ```powershell
  java "-Djava.rmi.server.hostname=<IP_SERVEUR>" -cp out com.banque.server.ServeurRMI
  ```
- Sur la machine cliente (depuis la racine `Banque-rmi` contenant `security/`) : saisir `<IP_SERVEUR>` dans **Hôte** (ou lancer `java -cp out com.banque.client.BanqueGUI <IP_SERVEUR> 1099`), puis lancer les tests ou `BenchmarkClient <IP_SERVEUR> 1099 1000 distant`.
- Grâce au port fixe `1100`, seuls les ports TCP `1099` et `1100` doivent être autorisés dans le pare-feu du serveur.

---

## 4. Gestion de la sécurité : mécanismes implémentés et passage en production

### 4.1 Ce qui est implémenté dans le projet

| Couche sécurisée | Implémentation exacte | Fichier et lignes |
| :--- | :--- | :--- |
| **Chiffrement du transport (TLS 1.3 / 1.2)** | `SslRMIServerSocketFactory` côté serveur et `FabriqueClientTls` (dérivée de `SslRMIClientSocketFactory`) côté client, avec certificats PKCS12 dans `security/`. Les connexions sans TLS sont rejetées. | `SecuriteRMI.java` (lignes 76-127, 160-185), `ServeurRMI.java` (lignes 18-26) |
| **Authentification et contrôle d'accès** | Mots de passe hachés en `SHA-256` avec sel individuel (`MessageDigest.isEqual`), jetons signés en `HmacSHA256` expirant après 2 h, révocation à la déconnexion et vérification de propriété du compte à chaque appel. | `GestionnaireAuth.java` (lignes 49-181), `BanqueServiceImpl.java` (lignes 34-41, 66, 75, 90, 110, 145) |
| **Filtrage de la désérialisation (`ObjectInputFilter`)** | Liste blanche stricte des paquets autorisés (`com.banque.model.*`, `java.rmi.**`, `jdk.proxy1..4.*`, etc.), limites anti-DoS (`maxdepth=10`, `maxbytes=2097152`) et rejet par défaut (`!*`) de toute autre classe. | `SecuriteRMI.java` (lignes 36-73) |
| **Surface réseau réduite (ports fixes)** | Registre sur le port `1099` et service exporté sur le port fixe `1100` via `super(portService, csf, ssf)`, sans port éphémère aléatoire. | `ServeurRMI.java` (lignes 11-12, 23-26), `BanqueServiceImpl.java` (lignes 24-26) |
| **Intégrité des soldes et validation serveur** | Revalidation de chaque entrée côté serveur, `ConcurrentHashMap`, `AtomicInteger`, verrous `synchronized (c)` par compte, ordre canonique (`compareTo`) contre les deadlocks et copie défensive de l'historique. | `BanqueServiceImpl.java` (lignes 43-149), `Compte.java` (ligne 26) |
| **Délais TCP anti-blocage** | Timeouts de connexion (`5 000 ms`) et de réponse (`15 000 ms`) appliqués sur la socket avant la poignée de main TLS. | `SecuriteRMI.java` (lignes 33-34, 165-170) |

### 4.2 Ce qu'il reste à adapter pour une mise en production bancaire

Deux éléments propres au contexte pédagogique seraient remplacés en environnement réel :
1. **Certificats de démonstration :** remplacer `security/serveur-keystore.p12` (auto-signé) et son mot de passe de test par des certificats émis par l'autorité interne (PKI) de la banque, avec authentification mutuelle mTLS (`needClientAuth = true`) si les postes clients disposent de certificats.
2. **Stockage des utilisateurs et secrets :** sortir les comptes utilisateurs et le mot de passe du keystore du code source pour les charger depuis une base de données sécurisée (avec hachage lent type Argon2/bcrypt) et des variables d'environnement ou un coffre de secrets.

### 4.3 Résumé en 30 secondes pour l'oral

« Notre version RMI ne se limite pas à un transport en clair : elle chiffre le registre (`1099`) et le service (`1100`) en TLS 1.3 via `SslRMIServerSocketFactory`, fixe le port d'exportation pour simplifier le pare-feu, applique un filtre `ObjectInputFilter` en liste blanche contre les attaques de désérialisation Java, et impose une authentification avec jeton signé `HmacSHA256` et contrôle d'accès par compte. En production réelle, il resterait simplement à brancher la PKI de la banque et à déplacer les comptes utilisateurs hors du code vers une base dédiée. »

---

## 5. Questions probables du jury et réponses prêtes

1. **Comment gérez-vous deux virements simultanés sur les mêmes comptes sans interblocage ?**
   Dans `BanqueServiceImpl.virer` (lignes 120-124), on acquiert toujours les deux verrous dans l'ordre alphabétique des numéros de compte (`compareTo`). Deux threads qui virent entre `CPT-001` et `CPT-002` en sens inverse demandent d'abord le verrou de `CPT-001`, puis celui de `CPT-002`, ce qui supprime tout cycle d'attente.
2. **Pourquoi `Compte.getHistorique()` retourne-t-il `new ArrayList<>(historique)` ?**
   Pour éviter qu'un thread serveur n'ajoute une transaction dans la liste interne pendant que RMI sérialise la liste retournée au client.
3. **Comment différenciez-vous une règle métier ou un refus d'accès d'une coupure serveur ?**
   RMI enveloppe toute exception levée dans une méthode serveur dans une `ServerException`. Dans `ClientBanque.traduire` (lignes 139-146), `ServerException` devient `Type.METIER` (la session reste ouverte), tandis que `SSLException`, `ConnectException`, `SocketTimeoutException` ou `NoSuchObjectException` deviennent `Type.RESEAU` et ferment la session locale.
4. **Pourquoi faire 100 appels d'échauffement avant de mesurer les 1 000 appels ?**
   Les premiers appels paient le chargement des classes, la poignée de main TLS initiale et l'interprétation avant optimisation JIT par la JVM. Les 100 appels d'échauffement stabilisent ces coûts afin de mesurer le régime établi.
5. **Pourquoi `listerHistorique` prend-il plus de temps que `consulterSolde` ?**
   `consulterSolde` renvoie un simple `double`, alors que `listerHistorique` sérialise et chiffre une `ArrayList` contenant 20 objets `Transaction` complets avec leurs chaînes de caractères.
6. **Comment l'interface reste-t-elle fluide pendant les 5 000 appels ou si le serveur ne répond pas ?**
   Les appels distants tournent en arrière-plan dans un `SwingWorker` (`BanqueGUI.executer` et `PanneauPerformance.lancer`), avec un timeout de connexion de 5 s et un timeout de réponse de 15 s appliqués dans `FabriqueClientTls`.
7. **Comment protégez-vous le serveur RMI contre les failles de désérialisation Java ?**
   `SecuriteRMI.installerFiltreDeserialisation` (lignes 57-64) installe un `ObjectInputFilter` en liste blanche qui n'accepte que nos classes (`com.banque.model.*`, `java.rmi.**`, `jdk.proxy1..4.*`) avec une profondeur maximale de 10 et rejette tout le reste (`!*`). Les appels sur une classe arbitraire sont bloqués avant même d'être instanciés.

---

## 6. Éléments pour la recommandation RMI vs gRPC (Question 5)

| Critère de l'énoncé | Observations sur notre projet RMI | Point de comparaison avec gRPC |
| :--- | :--- | :--- |
| **Facilité de développement** | Très rapide pour l'application de base (interface `Remote` + `Serializable`), mais l'ajout de TLS, du filtre `ObjectInputFilter` et du contrôle de session demande du code explicite côté serveur et client. | Demande un contrat `.proto` et la génération de stubs, mais TLS, codes d'erreur standardisés et intercepteurs d'authentification sont intégrés au framework. |
| **Interopérabilité** | Limitée à la JVM (Java uniquement, dépendance au protocole JRMP et à la sérialisation Java). | Multi-langages (Java, Python, Go, C#, TypeScript/gRPC-Web) grâce à Protobuf et HTTP/2. |
| **Performance** | Latence faible en réseau local TLS Java-à-Java (~0,9 à 1,7 ms mesurés en local), mais sérialisation Java plus verbeuse sur les listes d'objets (`listerHistorique`). | Sérialisation Protobuf binaire plus compacte, multiplexage HTTP/2 et streaming natif adapté aux historiques longs. |
| **Maintenance** | Évolution des classes `Serializable` fragile (`serialVersionUID`, incompatibilités entre versions) et deux ports TCP à maintenir (`1099` et `1100`). | Contrat `.proto` versionné avec compatibilité ascendante/descendante par numéros de champs, un seul port HTTP/2 facile à exposer derrière un proxy. |
| **Sécurité (transport et sérialisation)** | TLS 1.3 configurable via `SslRMI*SocketFactory`, mais sécurité absente par défaut et surface de désérialisation Java à verrouiller explicitement avec `ObjectInputFilter`. | TLS/mTLS natif sur HTTP/2 et décodage strict sur le schéma `.proto` sans exécution de désérialisation arbitraire de classes. |

**Piste de recommandation pour la banque coopérative :**
Si la banque maintient uniquement des postes internes en Java sans contrainte d'ouverture vers d'autres plateformes, Java RMI sécurisé (TLS + `ObjectInputFilter` + authentification) répond au besoin avec une faible latence. En revanche, pour une modernisation durable (clients web ou mobiles, services hétérogènes, passage derrière des reverse-proxys HTTP/2 et streaming d'historiques volumineux), **gRPC** reste plus adapté à long terme. *(Compléter cette synthèse avec les mesures chiffrées obtenues par le binôme gRPC selon le même protocole de 1 000 appels.)*

---

## 7. Répartition suggérée de la parole (8 à 10 minutes)

| Intervenant | Partie couverte | Durée indicative |
| :--- | :--- | :--- |
| Intervenant 1 | Contexte du cas pratique, architecture globale, entités `Transaction` / `Compte` / `SessionAuth` et contrat `BanqueService` | 2 min |
| Intervenant 2 | Côté serveur (`BanqueServiceImpl`, verrous contre les deadlocks, `ServeurRMI`), sécurité (`SecuriteRMI`, `GestionnaireAuth`, TLS, `ObjectInputFilter`, ports `1099`/`1100`) et client (`ClientBanque`) | 3 min |
| Intervenant 3 | Démonstration en direct (`BanqueGUI` : contrôle d'accès `jean` vs `conseiller`, 5 opérations, erreur métier vs réseau, onglet `Performance` sur 1 000 appels TLS et export CSV) | 3 min |
| Intervenant 4 (ou collectif) | Comparaison RMI vs gRPC (avec les chiffres gRPC du binôme), recommandation finale et réponses au jury | 2 min |
