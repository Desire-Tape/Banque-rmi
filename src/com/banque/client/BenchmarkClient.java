package com.banque.client;

import com.banque.model.SessionAuth;
import com.banque.rmi.BanqueService;
import com.banque.security.SecuriteRMI;
import com.banque.server.ServeurRMI;

import java.io.IOException;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.rmi.RemoteException;
import java.rmi.registry.LocateRegistry;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * Mesure du temps moyen de N appels RMI (question 4 du cas pratique).
 *
 * Usage : java com.banque.client.BenchmarkClient [hote] [port] [nbAppels] [scenario] [identifiant] [motDePasse]
 *   - hote        : "localhost" (même machine) ou l'adresse IP du serveur (deux machines)
 *   - port        : 1099 par défaut
 *   - nbAppels    : 1000 par défaut
 *   - scenario    : étiquette du fichier de résultats ; par défaut "local" ou "distant" selon l'hôte
 *   - identifiant : "conseiller" par défaut
 *   - motDePasse  : "banque2026" par défaut
 *
 * Protocole (à reproduire à l'identique côté gRPC pour que la comparaison soit juste) :
 *   1. Le serveur vient d'être (re)démarré : jeu de données initial.
 *   2. Préparation : CPT-003 est amené à 20 transactions (historique de référence).
 *   3. Échauffement : 100 appels de consulterSolde non mesurés (chargement des classes, JIT, connexion).
 *   4. Mesure : chaque opération est appelée N fois, chaque appel est chronométré individuellement
 *      avec System.nanoTime(). Seules les opérations sont mesurées (pas l'affichage).
 *        - consulterSolde    : CPT-001
 *        - deposer / retirer : 1 FCFA sur CPT-001
 *        - virer             : 1 FCFA de CPT-001 vers CPT-002
 *        - listerHistorique  : CPT-003 (20 transactions)
 *
 * Les résultats sont affichés et enregistrés dans resultats-rmi-<scenario>.csv (séparateur ';',
 * décimale ',', ouvrable directement dans Excel en français).
 */
public class BenchmarkClient {

    private static final int ECHAUFFEMENT = 100;
    private static final int TAILLE_HISTORIQUE_REFERENCE = 20;

    @FunctionalInterface
    private interface Appel {
        void executer() throws RemoteException;
    }

    private static class Resultat {
        final String operation;
        final double[] dureesMs;

        Resultat(String operation, double[] dureesMs) {
            this.operation = operation;
            this.dureesMs = dureesMs;
        }

        double moyenne() {
            double somme = 0;
            for (double d : dureesMs) {
                somme += d;
            }
            return somme / dureesMs.length;
        }

        double ecartType() {
            double m = moyenne();
            double somme = 0;
            for (double d : dureesMs) {
                somme += (d - m) * (d - m);
            }
            return Math.sqrt(somme / dureesMs.length);
        }

        double[] triees() {
            double[] copie = dureesMs.clone();
            Arrays.sort(copie);
            return copie;
        }

        double mediane() {
            double[] t = triees();
            int n = t.length;
            return n % 2 == 1 ? t[n / 2] : (t[n / 2 - 1] + t[n / 2]) / 2.0;
        }

        double percentile(double p) {
            double[] t = triees();
            int index = (int) Math.ceil(p * t.length) - 1;
            return t[Math.max(0, Math.min(t.length - 1, index))];
        }

        double min() {
            return triees()[0];
        }

        double max() {
            double[] t = triees();
            return t[t.length - 1];
        }

        double debit() {
            return 1000.0 / moyenne();
        }
    }

    public static void main(String[] args) throws Exception {
        SecuriteRMI.initialiserClient();

        final String hote = args.length > 0 ? args[0] : "localhost";
        final int port = args.length > 1 ? Integer.parseInt(args[1]) : ServeurRMI.PORT;
        final int n = args.length > 2 ? Integer.parseInt(args[2]) : 1000;
        final String scenario = args.length > 3 ? args[3] : (estLocal(hote) ? "local" : "distant");
        final String identifiant = args.length > 4 ? args[4] : "conseiller";
        final String motDePasse = args.length > 5 ? args[5] : "banque2026";

        BanqueService service = (BanqueService) LocateRegistry
                .getRegistry(hote, port, SecuriteRMI.creerFabriqueClientTls())
                .lookup(ServeurRMI.NOM_SERVICE);
        SessionAuth session = service.authentifier(identifiant, motDePasse);
        final String jeton = session.getJeton();

        System.out.println("=== Benchmark RMI sécurisé (TLS) : " + hote + ":" + port + " | " + n
                + " appels par opération | scénario : " + scenario + " | utilisateur : " + identifiant + " ===");

        List<Resultat> resultats = new ArrayList<>();
        try {
            // 2. Préparation de l'historique de référence
            int taille = service.listerHistorique(jeton, "CPT-003").size();
            for (int i = taille; i < TAILLE_HISTORIQUE_REFERENCE; i++) {
                service.deposer(jeton, "CPT-003", 1);
            }
            taille = service.listerHistorique(jeton, "CPT-003").size();
            System.out.println("Historique de CPT-003 : " + taille + " transaction(s) (référence : "
                    + TAILLE_HISTORIQUE_REFERENCE + ")");
            if (taille > TAILLE_HISTORIQUE_REFERENCE) {
                System.out.println("/!\\ Le serveur n'a pas été redémarré : les mesures ne sont pas comparables au protocole.");
            }

            // 3. Échauffement
            System.out.println("Échauffement : " + ECHAUFFEMENT + " appels...");
            for (int i = 0; i < ECHAUFFEMENT; i++) {
                service.consulterSolde(jeton, "CPT-001");
            }

            // 4. Mesure
            resultats.add(mesurer("consulterSolde", n, () -> service.consulterSolde(jeton, "CPT-001")));
            resultats.add(mesurer("deposer", n, () -> service.deposer(jeton, "CPT-001", 1)));
            resultats.add(mesurer("retirer", n, () -> service.retirer(jeton, "CPT-001", 1)));
            resultats.add(mesurer("virer", n, () -> service.virer(jeton, "CPT-001", "CPT-002", 1)));
            resultats.add(mesurer("listerHistorique", n, () -> service.listerHistorique(jeton, "CPT-003")));
        } finally {
            try {
                service.deconnecter(jeton);
            } catch (RemoteException ignore) {
                // fermeture best-effort de la session
            }
        }

        afficher(resultats);
        String fichier = "resultats-rmi-" + scenario + ".csv";
        try {
            enregistrer(fichier, scenario, n, resultats);
            System.out.println("\nRésultats enregistrés dans : " + new java.io.File(fichier).getAbsolutePath());
        } catch (IOException e) {
            System.err.println("Impossible d'écrire " + fichier + " : " + e.getMessage());
        }
    }

    private static Resultat mesurer(String operation, int n, Appel appel) throws RemoteException {
        System.out.print("Mesure de " + operation + "... ");
        double[] durees = new double[n];
        for (int i = 0; i < n; i++) {
            long debut = System.nanoTime();
            appel.executer();
            durees[i] = (System.nanoTime() - debut) / 1_000_000.0;
        }
        Resultat r = new Resultat(operation, durees);
        System.out.println(String.format(Locale.FRANCE, "moyenne %.3f ms", r.moyenne()));
        return r;
    }

    private static void afficher(List<Resultat> resultats) {
        System.out.println();
        System.out.println(String.format(Locale.FRANCE, "%-18s %10s %10s %10s %10s %10s %10s %14s",
                "Opération", "Moy (ms)", "Méd (ms)", "Min (ms)", "P95 (ms)", "Max (ms)", "Écart-type", "Débit (appel/s)"));
        System.out.println("-".repeat(104));
        for (Resultat r : resultats) {
            System.out.println(String.format(Locale.FRANCE, "%-18s %10.3f %10.3f %10.3f %10.3f %10.3f %10.3f %14.0f",
                    r.operation, r.moyenne(), r.mediane(), r.min(), r.percentile(0.95), r.max(), r.ecartType(),
                    r.debit()));
        }
    }

    private static void enregistrer(String fichier, String scenario, int n, List<Resultat> resultats)
            throws IOException {
        try (PrintWriter out = new PrintWriter(fichier, StandardCharsets.UTF_8)) {
            out.print('\uFEFF'); // BOM : Excel lit correctement les accents
            out.println("technologie;scenario;operation;nb_appels;moyenne_ms;mediane_ms;min_ms;p95_ms;max_ms;"
                    + "ecart_type_ms;debit_appels_s");
            for (Resultat r : resultats) {
                out.println(String.format(Locale.FRANCE, "RMI;%s;%s;%d;%.3f;%.3f;%.3f;%.3f;%.3f;%.3f;%.0f",
                        scenario, r.operation, n, r.moyenne(), r.mediane(), r.min(), r.percentile(0.95), r.max(),
                        r.ecartType(), r.debit()));
            }
        }
    }

    private static boolean estLocal(String hote) {
        return "localhost".equalsIgnoreCase(hote) || hote.startsWith("127.") || "::1".equals(hote);
    }
}
