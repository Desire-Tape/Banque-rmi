# Support d'exposé : Application bancaire Java RMI (Cas pratique 2)

Ce document sert de fil conducteur pour présenter le volet **Java RMI** du cas pratique *Modernisation d'une application bancaire : RMI ou gRPC ?*. Il relie l'énoncé au code du projet `Banque-rmi`, détaille chaque fichier avec ses numéros de lignes, et fournit le scénario complet de démonstration pour la soutenance.

## 1. Contexte du cas pratique et architecture du projet

### Rappel de l'énoncé et correspondance avec le projet

Une banque coopérative souhaite moderniser son application de gestion de comptes en comparant Java RMI et gRPC. Le dépôt `Banque-rmi` couvre la partie Java RMI ainsi que le protocole de mesure :

| Exigence du cas pratique | Traduction dans `Banque-rmi` | Fichiers concernés |
| :--- | :--- | :--- |
| 1. Définir 5 opérations (`consulterSolde`, `deposer`, `retirer`, `virer`, `listerHistorique`) | Contrat distant et implémentation thread-safe sur 3 comptes en mémoire | `BanqueService.java`, `BanqueServiceImpl.java`, `Compte.java`, `Transaction.java` |
| 2. Version RMI : interface distante, export, `rmiregistry`, exceptions réseau | Extension de `Remote`, `UnicastRemoteObject`, `LocateRegistry.createRegistry(1099)`, traduction des `RemoteException` | `BanqueService.java`, `ServeurRMI.java`, `ClientBanque.java`, `BanqueClientException.java` |
| 3. Version gRPC (contrats `.proto`, streaming de l'historique) | Réalisée par le binôme gRPC avec le même jeu de données (`CPT-001`, `CPT-002`, `CPT-003`) | Jeu de données standardisé dans `BanqueServiceImpl.java` |
| 4. Temps moyen de 1 000 appels (local puis deux machines) | Protocole identique : préparation `CPT-003`, 100 appels d'échauffement, `N` appels chronométrés par `System.nanoTime()` | `PanneauPerformance.java`, `BenchmarkClient.java`, `GUIDE_TESTS_DEUX_APPAREILS.md` |
| 5. Recommandation (facilité, interopérabilité, performance, maintenance) | Éléments factuels issus de l'implémentation RMI et des mesures | Section 6 de ce document |

### Arborescence des sources

```text
src/
├── Main.java                                  (modèle IntelliJ par défaut, non utilisé par l'application)
└── com/banque/
    ├── model/
    │   ├── Transaction.java                   (entité sérialisable d'une écriture comptable)
    │   └── Compte.java                        (entité sérialisable d'un compte et son historique)
    ├── rmi/
    │   └── BanqueService.java                 (interface distante RMI exposant les 5 opérations)
    ├── server/
    │   ├── BanqueServiceImpl.java             (logique métier, verrous par compte, export RMI)
    │   └── ServeurRMI.java                    (démarrage du registre port 1099 et publication)
    └── client/
        ├── BanqueClientException.java         (distinction erreur METIER vs RESEAU)
        ├── ClientBanque.java                  (façade client, timeouts TCP, vérification de liaison)
        ├── BanqueGUI.java                     (interface Swing à deux onglets, appels via SwingWorker)
        ├── PanneauPerformance.java            (onglet de test en direct et export CSV)
        └── BenchmarkClient.java               (client de benchmark en ligne de commande)
```

### Flux d'un appel distant

```text
BanqueGUI / PanneauPerformance / BenchmarkClient
        │
        ▼
  ClientBanque  ──(lookup port 1099)──▶  ServeurRMI (LocateRegistry)
        │                                        │
        │                                  renvoie le stub RMI
        ▼
   Stub RMI  ══════(TCP + sérialisation Java)══════▶  BanqueServiceImpl (UnicastRemoteObject)
                                                               │
                                                               ▼
                                                    Compte & Transaction (Serializable)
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
- `implements Serializable` et `serialVersionUID = 1L` (lignes 7-8) : en RMI, un objet métier non distant renvoyé par le serveur passe par valeur. La JVM le sérialise en binaire sur le flux TCP pour le reconstruire côté client.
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
- `getHistorique()` retourne `new ArrayList<>(historique)` (ligne 26) : cette copie défensive évite qu'un autre thread ne modifie la liste interne pendant qu'elle est sérialisée sur le réseau ou parcourue par le serveur.

---

### 2.3 `src/com/banque/rmi/BanqueService.java` (24 lignes)

**Rôle :** contrat distant partagé entre le serveur et tous les clients.

**Code complet (lignes 8-24) :**
```java
public interface BanqueService extends Remote {

    // 1. Consulter un solde
    double consulterSolde(String numeroCompte) throws RemoteException;

    // 2. Déposer de l'argent
    double deposer(String numeroCompte, double montant) throws RemoteException;

    // 3. Retirer de l'argent
    double retirer(String numeroCompte, double montant) throws RemoteException;

    // 4. Virer entre deux comptes
    boolean virer(String compteSource, String compteDestination, double montant) throws RemoteException;

    // 5. Lister l'historique des transactions
    List<Transaction> listerHistorique(String numeroCompte) throws RemoteException;
}
```

**Points à retenir pour l'exposé :**
- Deux obligations imposées par Java RMI : l'interface étend `java.rmi.Remote` (ligne 8) et chaque méthode déclare `throws RemoteException` (lignes 11-23) pour signaler les pannes de transport réseau.

---

### 2.4 `src/com/banque/server/BanqueServiceImpl.java` (130 lignes)

**Rôle :** implémente les 5 opérations métier, exporte l'objet distant et garantit la cohérence des soldes en accès concurrent.

**Extraits clés :**
- **Exportation et jeu de données initial (lignes 14-26) :**
  ```java
  public class BanqueServiceImpl extends UnicastRemoteObject implements BanqueService {
      private final Map<String, Compte> comptes = new ConcurrentHashMap<>();
      private final AtomicInteger compteurTx = new AtomicInteger(1);

      public BanqueServiceImpl() throws RemoteException {
          super();
          // Jeu de données standardisé partagé avec le binôme gRPC
          comptes.put("CPT-001", new Compte("CPT-001", "Kouassi Jean", 500000.0));
          comptes.put("CPT-002", new Compte("CPT-002", "Touré Aminata", 250000.0));
          comptes.put("CPT-003", new Compte("CPT-003", "Koné Ibrahim", 100000.0));
      }
  ```
- **Validation des entrées (lignes 28-43) :** `getCompteExistant` normalise le numéro (`trim().toUpperCase()`) et lève `RemoteException` si le compte est inconnu ; `verifierMontantPositif` refuse tout montant inférieur ou égal à `0`.
- **Verrouillage fin par compte (`consulterSolde`, `deposer`, `retirer`, lignes 50-87) :** chaque opération acquiert `synchronized (c)` sur le compte ciblé uniquement, plutôt que de bloquer tout le serveur.
- **Virement sans interblocage (`virer`, lignes 90-121) :**
  ```java
  if (src.getNumeroCompte().equals(dst.getNumeroCompte())) {
      throw new RemoteException("Impossible d'effectuer un virement vers le même compte.");
  }

  // Verrouillage ordonné pour éviter tout interblocage (deadlock)
  Compte premierVerrou = src.getNumeroCompte().compareTo(dst.getNumeroCompte()) < 0 ? src : dst;
  Compte secondVerrou = (premierVerrou == src) ? dst : src;

  synchronized (premierVerrou) {
      synchronized (secondVerrou) {
          if (src.getSolde() < montant) {
              throw new RemoteException("Solde insuffisant pour le virement depuis " + src.getNumeroCompte());
          }
          src.setSolde(src.getSolde() - montant);
          dst.setSolde(dst.getSolde() + montant);
          ...
      }
  }
  ```

**Points à retenir pour l'exposé :**
- L'héritage de `UnicastRemoteObject` avec `super()` (lignes 14 et 21) exporte l'objet sur un port TCP attribué par le système et génère le stub côté serveur.
- L'ordre canonique des verrous (`compareTo`, lignes 100-104) empêche un deadlock si un client vire de `CPT-001` vers `CPT-002` en même temps qu'un autre vire de `CPT-002` vers `CPT-001`.
- Le virement génère deux transactions liées partageant le même préfixe (`txId + "-E"` pour le débit, `txId + "-R"` pour le crédit, lignes 111-117).
- `listerHistorique` (lignes 124-129) renvoie toute la liste d'un bloc, contrairement au streaming serveur demandé côté gRPC.

---

### 2.5 `src/com/banque/server/ServeurRMI.java` (32 lignes)

**Rôle :** point d'entrée du serveur.

**Extrait clé (lignes 8-20) :**
```java
public static final int PORT = 1099;
public static final String NOM_SERVICE = "BanqueService";

public static void main(String[] args) {
    try {
        Registry registry = LocateRegistry.createRegistry(PORT);
        BanqueService service = new BanqueServiceImpl();
        registry.rebind(NOM_SERVICE, service);
```

**Points à retenir pour l'exposé :**
- Le registre RMI est démarré dans le code (`createRegistry(1099)`, ligne 14) : aucun processus `rmiregistry` séparé à lancer manuellement.
- `rebind` (ligne 20) associe l'objet exporté au nom logique `"BanqueService"`.
- Sur deux machines distinctes, on démarre le serveur avec `"-Djava.rmi.server.hostname=<IP_SERVEUR>"` afin que le stub renvoyé contienne l'adresse IP réseau et non `127.0.0.1`.

---

### 2.6 `src/com/banque/client/BanqueClientException.java` (25 lignes)

**Rôle :** classe d'exception utilisée côté client pour séparer les erreurs métier des pannes réseau.

**Extrait clé (lignes 10-25) :**
```java
public class BanqueClientException extends Exception {
    public enum Type { METIER, RESEAU }

    private final Type type;
    ...
    public boolean estErreurReseau() { return type == Type.RESEAU; }
}
```

**Points à retenir pour l'exposé :**
- Cette distinction évite qu'une erreur métier (par exemple « Solde insuffisant ») ne déconnecte le client de l'interface graphique.

---

### 2.7 `src/com/banque/client/ClientBanque.java` (193 lignes)

**Rôle :** façade client qui encapsule le stub RMI, les délais réseau et la traduction des exceptions. Aucun code d'affichage graphique ne s'y trouve.

**Extraits clés :**
- **Timeouts TCP (lignes 37-65) :**
  ```java
  public static final int DELAI_CONNEXION_MS = 5_000;
  public static final int DELAI_REPONSE_MS = 15_000;

  static {
      System.setProperty("sun.rmi.transport.tcp.handshakeTimeout", String.valueOf(DELAI_CONNEXION_MS));
      System.setProperty("sun.rmi.transport.tcp.responseTimeout", String.valueOf(DELAI_REPONSE_MS));
      ...
      RMISocketFactory.setSocketFactory(new RMISocketFactory() { ... });
  }
  ```
- **Connexion et vérification réelle (lignes 83-114) :**
  ```java
  public synchronized void connecter(String hote, int port) throws BanqueClientException {
      service = null;
      try {
          Registry registre = LocateRegistry.getRegistry(hote, port);
          BanqueService stub = (BanqueService) registre.lookup(ServeurRMI.NOM_SERVICE);
          verifierLiaison(stub);
          service = stub;
      ...
  }

  private static void verifierLiaison(BanqueService stub) throws RemoteException {
      try {
          stub.consulterSolde("");
      } catch (ServerException reponseMetier) {
          // Le serveur a répondu : liaison OK.
      }
  }
  ```
- **Traduction `ServerException` vs panne réseau (lignes 160-192) :**
  ```java
  private BanqueClientException traduire(RemoteException e) {
      if (e instanceof ServerException) {
          Throwable cause = e.getCause();
          String message = (cause != null && cause.getMessage() != null) ? cause.getMessage() : e.getMessage();
          return new BanqueClientException(BanqueClientException.Type.METIER, message, e);
      }
      service = null; // le stub n'est plus fiable : l'interface repassera en "déconnecté"
      return new BanqueClientException(BanqueClientException.Type.RESEAU, messageReseau(e), e);
  }
  ```

**Points à retenir pour l'exposé :**
- Sans `RMISocketFactory` et les timeouts (lignes 37-62), une adresse IP injoignable bloque l'appelant pendant environ 20 secondes.
- `verifierLiaison` (lignes 108-114) détecte immédiatement un stub qui pointe sur une adresse locale inaccessible en envoyant un appel test réel (`consulterSolde("")`).
- En RMI, une `RemoteException` levée par le serveur arrive au client enveloppée dans une `ServerException` (ligne 161). Toute autre `RemoteException` (`NoSuchObjectException`, `UnknownHostException`, `ConnectException`, `SocketTimeoutException`, `EOFException`, lignes 170-191) invalide le stub (`service = null`) et affiche un message clair en français.

---

### 2.8 `src/com/banque/client/BanqueGUI.java` (656 lignes)

**Rôle :** interface graphique Swing pour piloter l'application en direct pendant la présentation.

**Extraits clés :**
- **Organisation en deux onglets (lignes 147-150) :**
  ```java
  JTabbedPane onglets = new JTabbedPane();
  onglets.addTab("Opérations bancaires", centre);
  onglets.addTab("Performance (temps moyen)", panneauPerformance);
  add(onglets, BorderLayout.CENTER);
  ```
- **Chronométrage et exécution hors thread graphique (`releve` et `executer`, lignes 436-471) :**
  ```java
  private Releve releve(String compte, OperationBancaire operation) throws BanqueClientException {
      long debut = System.nanoTime();
      Double solde = operation.executer();
      long duree = (System.nanoTime() - debut) / 1_000_000;
      if (solde == null) {
          solde = client.consulterSolde(compte);
      }
      return new Releve(solde, client.listerHistorique(compte), duree);
  }
  ```
- **Gestion cohérente des états (lignes 501-517) :** `majEtatInterface()` désactive les boutons bancaires et de déconnexion pendant qu'un appel ou le benchmark s'exécute (`actif = connecte && !enCours && !testEnCours`).

**Points à retenir pour l'exposé :**
- Tous les appels RMI passent par `SwingWorker` (`executer`, ligne 447) : la fenêtre reste réactive même si le serveur tarde à répondre.
- La barre de statut (ligne 480) affiche la durée de l'appel RMI principal en millisecondes après chaque opération manuelle.

---

### 2.9 `src/com/banque/client/PanneauPerformance.java` (655 lignes)

**Rôle :** onglet intégré permettant de lancer le test de `1 000` appels directement depuis l'interface et d'observer le temps moyen en direct pendant la soutenance.

**Extraits clés :**
- **Protocole et boucle de mesure (lignes 57-60 et 307-345) :**
  ```java
  static final String[] OPERATIONS = {"consulterSolde", "deposer", "retirer", "virer", "listerHistorique"};
  private static final int ECHAUFFEMENT = 100;
  private static final int TAILLE_HISTORIQUE_REFERENCE = 20;
  private static final long INTERVALLE_RAFRAICHISSEMENT_NS = 50_000_000L;
  ```
  ```java
  for (int k = 0; k < appels.length; k++) {
      double[] durees = new double[n];
      long dernierAffichage = 0;
      for (int i = 0; i < n; i++) {
          if (isCancelled()) {
              return null;
          }
          long debut = System.nanoTime();
          appels[k].executer();
          long fin = System.nanoTime();
          durees[i] = (fin - debut) / 1_000_000.0;
          if (i == 0 || i == n - 1 || fin - dernierAffichage >= INTERVALLE_RAFRAICHISSEMENT_NS) {
              publish(calculer(k, durees, i + 1, n));
              dernierAffichage = System.nanoTime();
          }
      }
  }
  ```

**Points à retenir pour l'exposé :**
- Le protocole est identique à `BenchmarkClient` : historique de `CPT-003` complété à 20 transactions, 100 appels d'échauffement non mesurés (pour la compilation JIT et la mise en place de la connexion), puis `N` appels mesurés par opération.
- Chaque appel est chronométré seul avec `System.nanoTime()` (lignes 334-337). Le calcul statistique et le rafraîchissement graphique (`publish(...)` toutes les 50 ms maximum) se font en dehors de la fenêtre chronométrée.
- En fin de test, un avertissement ambre s'affiche si le serveur n'avait pas été redémarré avant la mesure (historique de `CPT-003` > 20, lignes 316-320).
- Le bouton **Exporter en CSV** (lignes 484-509) génère un fichier compatible Excel en français (UTF-8 avec BOM, séparateur `;`, décimale `,`).

---

### 2.10 `src/com/banque/client/BenchmarkClient.java` (196 lignes)

**Rôle :** client autonome en ligne de commande reproduisant le même protocole sans interface graphique.

**Extrait clé (lignes 107-148) :**
```java
final String hote = args.length > 0 ? args[0] : "localhost";
final int port = args.length > 1 ? Integer.parseInt(args[1]) : ServeurRMI.PORT;
final int n = args.length > 2 ? Integer.parseInt(args[2]) : 1000;
final String scenario = args.length > 3 ? args[3] : (estLocal(hote) ? "local" : "distant");
...
String fichier = "resultats-rmi-" + scenario + ".csv";
```

**Points à retenir pour l'exposé :**
- Utile pour lancer des séries de mesures automatisées en local (`local`) ou entre deux machines (`distant`) avec sortie directe vers `resultats-rmi-local.csv` ou `resultats-rmi-distant.csv`.

---

## 3. Scénario de démonstration pour l'exposé (pas à pas)

### Check-list 2 minutes avant de passer

1. Vérifier que le dossier `C:\Users\Jordan\IdeaProjects\Banque-rmi` est ouvert dans un terminal et compilé dans `out/` :
   ```powershell
   cd C:\Users\Jordan\IdeaProjects\Banque-rmi
   $files = Get-ChildItem -Recurse src -Filter *.java | ForEach-Object { $_.FullName }
   javac -encoding UTF-8 -d out $files
   ```
2. Vérifier qu'aucun ancien serveur ne tourne déjà sur le port `1099` (`Get-NetTCPConnection -LocalPort 1099`).
3. Préparer deux terminaux côte à côte : Terminal 1 (Serveur) et Terminal 2 (Client).

### Étape 1 : Démarrage du serveur et connexion (1 min)

- **Terminal 1 (Serveur) :**
  ```powershell
  cd C:\Users\Jordan\IdeaProjects\Banque-rmi
  java -cp out com.banque.server.ServeurRMI
  ```
  *Commentaire oral :* montrer dans la console que le registre RMI démarre sur le port `1099`, publie `BanqueService` et initialise `CPT-001`, `CPT-002` et `CPT-003`.

- **Terminal 2 (Interface graphique) :**
  ```powershell
  cd C:\Users\Jordan\IdeaProjects\Banque-rmi
  java -cp out com.banque.client.BanqueGUI
  ```
  Cliquer sur **Se connecter**. Montrer que le voyant passe au vert (**Connecté**) et que le solde initial de `CPT-001` (`500 000 FCFA`) s'affiche.

### Étape 2 : Démonstration des 5 opérations bancaires (2 min)

Dans l'onglet **Opérations bancaires** :
1. **Consultation (`consulterSolde`) :** sélectionner `CPT-002` puis cliquer sur **Consulter le solde** (`250 000 FCFA`), puis revenir sur `CPT-001` (`500 000 FCFA`).
2. **Dépôt (`deposer`) :** sur `CPT-001`, saisir `50000`, cliquer sur **Déposer**. Montrer le nouveau solde (`550 000 FCFA`), la ligne `Dépôt` dans l'historique et la durée d'appel RMI en barre de statut.
3. **Retrait (`retirer`) :** sur `CPT-001`, saisir `20000`, cliquer sur **Retirer** (`530 000 FCFA`).
4. **Virement (`virer`) :** de `CPT-001` vers `CPT-002`, saisir `30000`, cliquer sur **Effectuer le virement**. `CPT-001` revient à `500 000 FCFA` avec une ligne `Virement émis`.
5. **Historique (`listerHistorique`) :** sélectionner `CPT-002` et cliquer sur **Actualiser l'historique** pour montrer le crédit (`280 000 FCFA`) et la ligne `Virement reçu` portant le même préfixe de référence `TX-xxxx`.

### Étape 3 : Erreur métier vs erreur réseau (1 min 30)

1. **Erreur métier :** sélectionner `CPT-003`, saisir `999999` et cliquer sur **Retirer**. Montrer la fenêtre d'avertissement (« Solde insuffisant ») : le solde reste à `100 000 FCFA` et le voyant reste vert (**Connecté**).
2. **Erreur réseau :** dans le Terminal 1, arrêter le serveur avec `Ctrl+C`. Dans l'interface, cliquer sur **Consulter le solde**. Montrer le message d'erreur réseau traduit et le passage automatique au voyant rouge (**Déconnecté**).
3. **Reconnexion avant le benchmark :** relancer `java -cp out com.banque.server.ServeurRMI` dans le Terminal 1, puis cliquer sur **Se connecter** dans l'interface. Cela remet aussi le serveur à l'état initial pour que la mesure suivante soit propre.

### Étape 4 : Test en temps réel des 1 000 appels (1 min 30)

1. Ouvrir l'onglet **Performance (temps moyen)**.
2. Vérifier que le compteur est sur `1 000` appels par opération et cliquer sur **Lancer le test**.
3. Commenter pendant l'exécution :
   - La barre passe par la préparation de `CPT-003` (20 transactions) puis les 100 appels d'échauffement.
   - Le grand compteur affiche la moyenne en direct de l'opération en cours, les barres horizontales se mettent à jour et le tableau affiche `Moyenne`, `Médiane`, `Min`, `P95`, `Max`, `Écart-type` et `Débit`.
   - Montrer la différence entre un appel retournant un `double` (`consulterSolde`) et `listerHistorique` qui sérialise 20 objets `Transaction`.
   - À titre indicatif, lors d'un test en local sur la machine de développement (`localhost:1099`, `1 000` appels par opération), la moyenne globale relevée était de `0,779 ms` (`0,478 ms` pour `consulterSolde`, `0,581 ms` pour `deposer`, `0,717 ms` pour `retirer`, `0,862 ms` pour `virer`, `1,259 ms` pour `listerHistorique`). Les valeurs exactes varient selon le matériel et la charge.
4. Cliquer sur **Exporter en CSV** pour montrer le fichier prêt pour Excel et la comparaison avec le binôme gRPC.

### Étape 5 : Variante sur deux appareils (si présentée ou expliquée)

- Sur la machine serveur (`<IP_SERVEUR>`) :
  ```powershell
  java "-Djava.rmi.server.hostname=<IP_SERVEUR>" -cp out com.banque.server.ServeurRMI
  ```
- Sur la machine cliente : saisir `<IP_SERVEUR>` dans le champ **Hôte** de `BanqueGUI` (ou lancer `java -cp out com.banque.client.BanqueGUI <IP_SERVEUR> 1099`), puis relancer l'onglet **Performance (temps moyen)** ou `BenchmarkClient <IP_SERVEUR> 1099 1000 distant`.
- Rappeler que le pare-feu de la machine serveur doit autoriser `java.exe` en trafic entrant sur le réseau privé (port `1099` du registre + port éphémère de `UnicastRemoteObject`).

---

## 4. Gestion de la sécurité : état actuel et durcissement

### 4.1 Ce qui est déjà sécurisé dans le code actuel

Le prototype applique déjà plusieurs contrôles côté serveur et client pour protéger la cohérence des comptes :

| Aspect couvert | Implémentation exacte | Fichier et lignes |
| :--- | :--- | :--- |
| **Validation serveur systématique** | Même si `BanqueGUI.lireMontant` filtre la saisie côté interface, le serveur recontrôle chaque appel : compte existant normalisé (`trim().toUpperCase()`), montant strictement positif, solde suffisant et refus d'un virement vers le même compte. Un client modifié ne peut pas contourner ces règles. | `BanqueServiceImpl.java` (lignes 28-43, 76-79, 95-97, 105-107) |
| **Intégrité des soldes en accès concurrent** | `ConcurrentHashMap`, `AtomicInteger` pour des références uniques `TX-xxxx`, verrou fin `synchronized (c)` par compte contre la double dépense (deux retraits simultanés dépassant le solde) et verrouillage ordonné (`compareTo`) contre les interblocages sur les virements. | `BanqueServiceImpl.java` (lignes 17-18, 52, 61, 75, 100-120) |
| **Copie défensive des données** | `getHistorique()` renvoie `new ArrayList<>(historique)` afin d'empêcher toute modification externe ou concurrente de la liste interne du compte. | `Compte.java` (ligne 26) |
| **Traçabilité des opérations** | Chaque dépôt, retrait ou virement produit une transaction horodatée et identifiée (`TX-0001`, `TX-0002-E` / `TX-0002-R`). | `Transaction.java` (lignes 10-22) et `BanqueServiceImpl.java` (lignes 64-66, 82-84, 111-117) |
| **Protection contre les blocages réseau** | Délais explicites de connexion (`5 000 ms`) et de réponse (`15 000 ms`) via `RMISocketFactory` et les propriétés TCP RMI pour éviter qu'un hôte injoignable ne fige le client. | `ClientBanque.java` (lignes 37-65) |

### 4.2 Limites actuelles du prototype et mesures pour la production

Pour rester simple et directement comparable au prototype gRPC, la maquette actuelle ne chiffre pas le trafic et ne demande pas d'authentification. Voici les quatre ajouts à prévoir pour un déploiement réel en banque :

1. **Chiffrement du transport (TLS/SSL) :**
   Par défaut, Java RMI échange les données en clair sur TCP (protocole JRMP). En production, on chiffre le registre et l'objet distant en passant `SslRMIClientSocketFactory` et `SslRMIServerSocketFactory` lors de la création du registre et de l'exportation de `BanqueServiceImpl` (ou en utilisant TLS/mTLS natif sous gRPC).
2. **Authentification et contrôle d'accès :**
   Aujourd'hui, aucun identifiant ni mot de passe n'est demandé : tout client qui atteint le port `1099` peut consulter ou débiter les trois comptes. En production, on ajoute une authentification (jeton de session signé après connexion ou certificats clients mTLS) et une vérification que l'utilisateur connecté possède le compte ciblé avant d'exécuter l'opération.
3. **Filtrage de la désérialisation Java :**
   RMI repose sur `java.io.Serializable`. Si un serveur accepte des objets Java sérialisés sans contrôle, un attaquant peut envoyer des classes inattendues (attaque par *gadget chain*). Sur JDK 21 (et depuis Java 9), on bloque ce risque en activant un filtre `ObjectInputFilter` ou l'option JVM suivante au démarrage du serveur :
   ```powershell
   java "-Djdk.serialFilter=com.banque.model.*;java.lang.*;java.util.ArrayList;!*" "-Djava.rmi.server.hostname=<IP_SERVEUR>" -cp out com.banque.server.ServeurRMI
   ```
   Sous gRPC, Protocol Buffers évite naturellement ce problème car seules les structures décrites dans le fichier `.proto` sont décodées.
4. **Réduction de la surface réseau (pare-feu) :**
   Actuellement, `BanqueServiceImpl` appelle `super()` et ouvre un port TCP éphémère aléatoire en plus du port `1099`. En production, on fixe le port d'exportation avec `super(portService)` afin de n'ouvrir que deux ports connus dans le pare-feu et restreindre l'accès au sous-réseau interne.

### 4.3 Résumé en 30 secondes pour l'oral

« Côté sécurité, notre prototype garantit déjà l'intégrité des données côté serveur : toutes les validations métier (solde suffisant, montant positif, compte existant) sont exécutées sur le serveur, et les verrous `synchronized` ordonnés empêchent la double dépense comme les deadlocks en accès concurrent. En revanche, comme il s'agit d'une maquette de comparaison sur réseau local, les échanges JRMP circulent en clair sans authentification. Pour passer en production avec RMI, il faut activer TLS via `SslRMIServerSocketFactory`, ajouter une authentification avec contrôle d'accès par compte, fixer le port d'exportation pour le pare-feu et activer `-Djdk.serialFilter` contre les attaques de désérialisation. »

---

## 5. Questions probables du jury et réponses prêtes

1. **Comment gérez-vous deux virements simultanés sur les mêmes comptes sans interblocage ?**
   Dans `BanqueServiceImpl.virer` (lignes 100-104), on acquiert toujours les deux verrous dans l'ordre alphabétique des numéros de compte (`compareTo`). Deux threads qui virent entre `CPT-001` et `CPT-002` en sens inverse demandent donc d'abord le verrou de `CPT-001`, puis celui de `CPT-002`, ce qui supprime le cycle d'attente.
2. **Pourquoi `Compte.getHistorique()` retourne-t-il `new ArrayList<>(historique)` ?**
   Pour éviter qu'un thread serveur n'ajoute une transaction dans la liste interne pendant que RMI sérialise la liste retournée au client (ce qui provoquerait une `ConcurrentModificationException`).
3. **Comment différenciez-vous une règle métier refusée d'une coupure serveur côté client ?**
   RMI enveloppe toute exception levée à l'intérieur d'une méthode serveur dans une `ServerException`. Dans `ClientBanque.traduire` (lignes 160-168), une `ServerException` devient `Type.METIER` (la connexion reste active), alors que `ConnectException`, `SocketTimeoutException` ou `NoSuchObjectException` deviennent `Type.RESEAU` et remettent `service = null`.
4. **Pourquoi faire 100 appels d'échauffement avant de mesurer les 1 000 appels ?**
   Les tout premiers appels paient le chargement des classes, l'ouverture de la connexion TCP et l'interprétation avant optimisation JIT par la JVM. Les 100 appels d'échauffement stabilisent ces coûts afin de mesurer le régime établi.
5. **Pourquoi `listerHistorique` prend-il plus de temps que `consulterSolde` ?**
   `consulterSolde` renvoie un simple `double` (8 octets de donnée), alors que `listerHistorique` sérialise en Java une `ArrayList` contenant 20 objets `Transaction` complets avec leurs chaînes de caractères.
6. **Comment l'interface reste-t-elle fluide pendant les 5 000 appels ou si le serveur ne répond pas ?**
   Les appels distants s'exécutent en arrière-plan dans un `SwingWorker` (`BanqueGUI.executer` et `PanneauPerformance.lancer`), avec un timeout de connexion de 5 s et un timeout de réponse de 15 s configurés dans `ClientBanque`.
7. **Votre application RMI est-elle sécurisée sur le réseau ?**
   Sur l'intégrité applicative, oui : le serveur revalide toutes les règles métier, protège les soldes par des verrous ordonnés et isole la liste d'historique par copie défensive. Sur le plan réseau en revanche, le prototype fonctionne sans chiffrement ni authentification pour faciliter les mesures en laboratoire. En production, on ajoute TLS (`SslRMIClientSocketFactory` / `SslRMIServerSocketFactory`), un contrôle d'accès par utilisateur, un port d'exportation fixe et un filtre de désérialisation `-Djdk.serialFilter`.

---

## 6. Éléments pour la recommandation RMI vs gRPC (Question 5)

| Critère de l'énoncé | Observations sur notre projet RMI | Point de comparaison avec gRPC |
| :--- | :--- | :--- |
| **Facilité de développement** | Très rapide en pur Java : une interface `Remote`, des classes `Serializable`, aucun outil de génération ni fichier `.proto`. | Demande d'écrire un contrat `.proto`, de configurer `protoc`/Maven/Gradle et de convertir entre messages générés et objets métier. |
| **Interopérabilité** | Limitée à la JVM (Java uniquement, dépendance à la sérialisation Java). | Multi-langages (Java, Python, Go, C#, TypeScript/gRPC-Web) grâce à Protobuf et HTTP/2. |
| **Performance** | Très faible latence en réseau local Java-à-Java (~0,5 à 1,3 ms mesurés en local), mais sérialisation Java plus verbeuse sur les listes d'objets (`listerHistorique`). | Sérialisation Protobuf binaire plus compacte, multiplexage HTTP/2 et streaming natif adapté aux historiques longs. |
| **Maintenance** | Évolution des classes `Serializable` fragile (`serialVersionUID`, incompatibilités entre versions) et gestion réseau moins adaptée aux proxys/pare-feux (ports éphémères RMI). | Contrat `.proto` versionné avec compatibilité ascendante/descendante par numéros de champs, un seul port HTTP/2 facile à exposer derrière un proxy. |
| **Sécurité (transport et sérialisation)** | Protocole JRMP en clair par défaut (TLS à configurer avec `SslRMI*SocketFactory`), surface de désérialisation Java à restreindre via `ObjectInputFilter`, et deux ports à ouvrir (dont un éphémère si non fixé). | TLS et authentification mutuelle mTLS natifs sur HTTP/2, décodage strict sur le schéma `.proto` (sans désérialisation arbitraire de classes) et un seul port réseau à exposer. |

**Piste de recommandation pour la banque coopérative :**
Si la banque maintient uniquement des postes internes en Java sans contrainte d'ouverture vers d'autres plateformes, Java RMI permet une mise en œuvre rapide et performante sur réseau local. En revanche, dans une optique de modernisation durable (clients web ou mobiles, ajout de services dans d'autres langages, passage à travers des pare-feux ou streaming d'historiques volumineux), **gRPC** répond mieux aux contraintes d'interopérabilité, d'évolution du contrat et d'exploitation réseau. *(Compléter cette synthèse avec les mesures chiffrées obtenues par le binôme gRPC selon le même protocole de 1 000 appels.)*

---

## 7. Répartition suggérée de la parole (8 à 10 minutes)

| Intervenant | Partie couverte | Durée indicative |
| :--- | :--- | :--- |
| Intervenant 1 | Contexte du cas pratique, architecture globale, entités `Transaction` / `Compte` et contrat `BanqueService` | 2 min |
| Intervenant 2 | Côté serveur (`BanqueServiceImpl`, verrous contre les deadlocks, `ServeurRMI`), côté client (`ClientBanque`, timeouts, exceptions) et sécurité (validation serveur, TLS, filtre de désérialisation) | 2 min 30 |
| Intervenant 3 | Démonstration en direct (`BanqueGUI` : 5 opérations, erreur métier vs réseau, puis onglet `Performance` sur 1 000 appels et export CSV) | 3 min 30 |
| Intervenant 4 (ou collectif) | Comparaison RMI vs gRPC (avec les chiffres gRPC du binôme), recommandation finale et réponses au jury | 2 min |
