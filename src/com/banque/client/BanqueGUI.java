package com.banque.client;

import com.banque.model.SessionAuth;
import com.banque.model.Transaction;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JPasswordField;
import javax.swing.JScrollPane;
import javax.swing.JTabbedPane;
import javax.swing.JTable;
import javax.swing.JTextField;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;
import javax.swing.UIManager;
import javax.swing.border.TitledBorder;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.function.Consumer;

/**
 * Interface graphique (Swing) du client bancaire RMI.
 *
 * Tous les appels distants sont exécutés dans un SwingWorker : l'interface ne se fige jamais,
 * même si le serveur est lent ou injoignable.
 *
 * Arguments optionnels : [hote] [port]   (ex. : java com.banque.client.BanqueGUI 192.168.1.20 1099)
 */
public class BanqueGUI extends JFrame {
    private static final long serialVersionUID = 1L;

    private static final Color BLEU = new Color(0x1F4E79);
    private static final Color VERT = new Color(0x2E7D32);
    private static final Color ROUGE = new Color(0xC62828);
    private static final Color GRIS = new Color(0x666666);
    private static final String[] COMPTES_CONNUS = {"CPT-001", "CPT-002", "CPT-003"};
    private static final String[][] PROFILS_DEMO = {
            {"conseiller — Tous les comptes", "conseiller", "banque2026"},
            {"jean — CPT-001", "jean", "jean123"},
            {"aminata — CPT-002", "aminata", "aminata123"},
            {"ibrahim — CPT-003", "ibrahim", "ibrahim123"}
    };

    private static final DecimalFormat FORMAT_MONTANT;

    static {
        DecimalFormatSymbols symboles = new DecimalFormatSymbols(Locale.FRANCE);
        symboles.setGroupingSeparator(' ');
        symboles.setDecimalSeparator(',');
        FORMAT_MONTANT = new DecimalFormat("#,##0.##", symboles);
    }

    private final ClientBanque client = new ClientBanque();

    // --- connexion
    private final JTextField champHote = new JTextField("localhost", 12);
    private final JTextField champPort = new JTextField("1099", 5);
    private final JComboBox<String> comboProfil = new JComboBox<>(new String[]{
            PROFILS_DEMO[0][0], PROFILS_DEMO[1][0], PROFILS_DEMO[2][0], PROFILS_DEMO[3][0]
    });
    private final JTextField champUtilisateur = new JTextField("conseiller", 10);
    private final JPasswordField champMotDePasse = new JPasswordField("banque2026", 10);
    private final JButton boutonConnexion = new JButton("Se connecter");
    private final JLabel voyant = new JLabel("● Déconnecté (TLS)");

    // --- compte / opérations
    private final JComboBox<String> comboCompte = new JComboBox<>(COMPTES_CONNUS);
    private final JLabel labelSolde = new JLabel("—", SwingConstants.LEFT);
    private final JButton boutonSolde = new JButton("Consulter le solde");
    private final JTextField champMontant = new JTextField(10);
    private final JButton boutonDepot = new JButton("Déposer");
    private final JButton boutonRetrait = new JButton("Retirer");
    private final JComboBox<String> comboDestination = new JComboBox<>(COMPTES_CONNUS);
    private final JTextField champMontantVirement = new JTextField(10);
    private final JButton boutonVirement = new JButton("Effectuer le virement");

    // --- historique
    private final ModeleHistorique modeleHistorique = new ModeleHistorique();
    private final JLabel titreHistorique = new JLabel("Historique");
    private final JButton boutonHistorique = new JButton("Actualiser l'historique");

    // --- statut
    private final JLabel barreStatut = new JLabel(" ");

    private boolean enCours = false;
    private boolean testEnCours = false;

    // --- onglet de mesure des performances
    private final PanneauPerformance panneauPerformance;

    public BanqueGUI(String hote, String port) {
        super("Banque coopérative — Client RMI");
        champHote.setText(hote);
        champPort.setText(port);

        setDefaultCloseOperation(EXIT_ON_CLOSE);
        setLayout(new BorderLayout(8, 8));
        ((JPanel) getContentPane()).setBorder(BorderFactory.createEmptyBorder(10, 10, 6, 10));

        add(construireBarreConnexion(), BorderLayout.NORTH);

        JPanel centre = new JPanel(new BorderLayout(10, 0));
        centre.setBorder(BorderFactory.createEmptyBorder(8, 4, 4, 4));
        centre.add(construireOperations(), BorderLayout.WEST);
        centre.add(construireHistorique(), BorderLayout.CENTER);

        panneauPerformance = new PanneauPerformance(client, () -> champHote.getText().trim(),
                new PanneauPerformance.Ecouteur() {
                    @Override
                    public void testDemarre() {
                        testEnCours = true;
                        majEtatInterface();
                    }

                    @Override
                    public void testTermine() {
                        testEnCours = false;
                        majEtatInterface();
                        if (client.estConnecte()) {
                            rafraichirCompte(); // les soldes de CPT-001 et CPT-002 ont changé pendant le test
                        }
                    }

                    @Override
                    public void erreur(Throwable erreur) {
                        traiterErreur(erreur);
                    }

                    @Override
                    public void statut(String message, Color couleur) {
                        BanqueGUI.this.statut(message, couleur);
                    }
                });

        JTabbedPane onglets = new JTabbedPane();
        onglets.addTab("Opérations bancaires", centre);
        onglets.addTab("Performance (temps moyen)", panneauPerformance);
        add(onglets, BorderLayout.CENTER);

        barreStatut.setBorder(BorderFactory.createEmptyBorder(4, 2, 2, 2));
        add(barreStatut, BorderLayout.SOUTH);

        branchezLesActions();
        majEtatInterface();

        setMinimumSize(new Dimension(1080, 680));
        setSize(1200, 750);
        setLocationRelativeTo(null);
        getRootPane().setDefaultButton(boutonConnexion);
    }

    // ================================================================== construction de l'interface

    private JPanel construireBarreConnexion() {
        JPanel barre = new JPanel();
        barre.setLayout(new BoxLayout(barre, BoxLayout.Y_AXIS));
        barre.setBorder(titre("Serveur RMI sécurisé (TLS + Authentification)"));

        JPanel ligneServeur = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 2));
        ligneServeur.add(new JLabel("Hôte :"));
        ligneServeur.add(champHote);
        ligneServeur.add(new JLabel("Port :"));
        ligneServeur.add(champPort);
        ligneServeur.add(new JLabel("Profil de démo :"));
        comboProfil.setPrototypeDisplayValue("conseiller — Tous les comptes    ");
        ligneServeur.add(comboProfil);
        ligneServeur.add(Box.createHorizontalStrut(10));
        voyant.setFont(voyant.getFont().deriveFont(Font.BOLD));
        ligneServeur.add(voyant);
        ligneServeur.setAlignmentX(LEFT_ALIGNMENT);

        JPanel ligneAuth = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 2));
        ligneAuth.add(new JLabel("Identifiant :"));
        ligneAuth.add(champUtilisateur);
        ligneAuth.add(new JLabel("Mot de passe :"));
        ligneAuth.add(champMotDePasse);
        ligneAuth.add(boutonConnexion);
        ligneAuth.setAlignmentX(LEFT_ALIGNMENT);

        barre.add(ligneServeur);
        barre.add(ligneAuth);
        return barre;
    }

    private JPanel construireOperations() {
        JPanel colonne = new JPanel(new GridBagLayout());
        GridBagConstraints c = new GridBagConstraints();
        c.gridx = 0;
        c.fill = GridBagConstraints.HORIZONTAL;
        c.weightx = 1;
        c.insets = new Insets(0, 0, 8, 0);

        // Carte 1 : compte et solde
        comboCompte.setEditable(true);
        labelSolde.setFont(labelSolde.getFont().deriveFont(Font.BOLD, 26f));
        labelSolde.setForeground(BLEU);
        JPanel carteCompte = carte("Compte");
        ligne(carteCompte, 0, "N° de compte", comboCompte);
        ligne(carteCompte, 1, "Solde", labelSolde);
        ligne(carteCompte, 2, null, boutonSolde);
        c.gridy = 0;
        colonne.add(carteCompte, c);

        // Carte 2 : dépôt / retrait
        JPanel carteOperation = carte("Dépôt / Retrait");
        ligne(carteOperation, 0, "Montant (FCFA)", champMontant);
        JPanel boutons = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        boutons.add(boutonDepot);
        boutons.add(boutonRetrait);
        ligne(carteOperation, 1, null, boutons);
        c.gridy = 1;
        colonne.add(carteOperation, c);

        // Carte 3 : virement
        comboDestination.setEditable(true);
        comboDestination.setSelectedItem("CPT-002");
        JPanel carteVirement = carte("Virement (depuis le compte sélectionné)");
        ligne(carteVirement, 0, "Vers le compte", comboDestination);
        ligne(carteVirement, 1, "Montant (FCFA)", champMontantVirement);
        ligne(carteVirement, 2, null, boutonVirement);
        c.gridy = 2;
        colonne.add(carteVirement, c);

        // pousse le tout vers le haut
        c.gridy = 3;
        c.weighty = 1;
        colonne.add(Box.createVerticalGlue(), c);

        colonne.setPreferredSize(new Dimension(370, 0));
        return colonne;
    }

    private JPanel construireHistorique() {
        JPanel panneau = new JPanel(new BorderLayout(6, 6));
        panneau.setBorder(titre("Historique des transactions"));

        JPanel entete = new JPanel(new BorderLayout());
        titreHistorique.setFont(titreHistorique.getFont().deriveFont(Font.BOLD));
        entete.add(titreHistorique, BorderLayout.WEST);
        entete.add(boutonHistorique, BorderLayout.EAST);
        panneau.add(entete, BorderLayout.NORTH);

        JTable table = new JTable(modeleHistorique);
        table.setRowHeight(24);
        table.setFillsViewportHeight(true);
        table.setAutoCreateRowSorter(false);
        table.getTableHeader().setReorderingAllowed(false);
        // Largeurs fixes minimales pour les colonnes courtes ; "Détails" prend la place restante.
        int[] largeurs = {145, 105, 105, 260, 80};
        for (int i = 0; i < largeurs.length; i++) {
            table.getColumnModel().getColumn(i).setPreferredWidth(largeurs[i]);
            if (i != 3) {
                table.getColumnModel().getColumn(i).setMinWidth(largeurs[i]);
            }
        }

        DefaultTableCellRenderer rendu = new DefaultTableCellRenderer() {
            private static final long serialVersionUID = 1L;

            @Override
            public Component getTableCellRendererComponent(JTable t, Object valeur, boolean selection,
                                                           boolean focus, int ligne, int colonne) {
                super.getTableCellRendererComponent(t, valeur, selection, focus, ligne, colonne);
                setHorizontalAlignment(colonne == 2 ? SwingConstants.RIGHT : SwingConstants.LEFT);
                if (!selection && (colonne == 1 || colonne == 2)) {
                    Transaction tx = modeleHistorique.getLigne(t.convertRowIndexToModel(ligne));
                    setForeground(estCredit(tx) ? VERT : ROUGE);
                } else if (!selection) {
                    setForeground(t.getForeground());
                }
                return this;
            }
        };
        for (int i = 0; i < table.getColumnCount(); i++) {
            table.getColumnModel().getColumn(i).setCellRenderer(rendu);
        }
        panneau.add(new JScrollPane(table), BorderLayout.CENTER);
        return panneau;
    }

    private static JPanel carte(String titre) {
        JPanel p = new JPanel(new GridBagLayout());
        p.setBorder(titre(titre));
        return p;
    }

    private static TitledBorder titre(String texte) {
        TitledBorder b = BorderFactory.createTitledBorder(texte);
        b.setTitleFont(b.getTitleFont() != null ? b.getTitleFont().deriveFont(Font.BOLD) : null);
        return b;
    }

    /** Ajoute une ligne "étiquette + composant" dans une carte (GridBagLayout). */
    private static void ligne(JPanel carte, int y, String etiquette, Component composant) {
        GridBagConstraints c = new GridBagConstraints();
        c.gridy = y;
        c.insets = new Insets(4, 6, 4, 6);
        c.anchor = GridBagConstraints.WEST;
        if (etiquette != null) {
            c.gridx = 0;
            JLabel label = new JLabel(etiquette);
            label.setMinimumSize(label.getPreferredSize());
            carte.add(label, c);
            c.gridx = 1;
            c.weightx = 1;
            c.fill = GridBagConstraints.HORIZONTAL;
            carte.add(composant, c);
        } else {
            c.gridx = 0;
            c.gridwidth = 2;
            carte.add(composant, c);
        }
    }

    // ================================================================== actions

    private void branchezLesActions() {
        comboProfil.addActionListener(e -> {
            int idx = comboProfil.getSelectedIndex();
            if (idx >= 0 && idx < PROFILS_DEMO.length) {
                champUtilisateur.setText(PROFILS_DEMO[idx][1]);
                champMotDePasse.setText(PROFILS_DEMO[idx][2]);
            }
        });
        boutonConnexion.addActionListener(e -> {
            if (client.estConnecte()) {
                deconnecter();
            } else {
                connecter();
            }
        });
        boutonSolde.addActionListener(e -> actionConsulter());
        boutonDepot.addActionListener(e -> actionDeposer());
        boutonRetrait.addActionListener(e -> actionRetirer());
        boutonVirement.addActionListener(e -> actionVirer());
        boutonHistorique.addActionListener(e -> actionConsulter());
    }

    private void connecter() {
        final String hote = champHote.getText().trim();
        final String identifiant = champUtilisateur.getText().trim();
        final String motDePasse = new String(champMotDePasse.getPassword());
        final int port;
        try {
            port = Integer.parseInt(champPort.getText().trim());
            if (port < 1 || port > 65535) {
                throw new NumberFormatException();
            }
        } catch (NumberFormatException ex) {
            erreurSaisie("Le port doit être un nombre compris entre 1 et 65535.");
            return;
        }
        if (hote.isEmpty()) {
            erreurSaisie("Veuillez saisir l'adresse du serveur.");
            return;
        }
        if (identifiant.isEmpty() || motDePasse.isEmpty()) {
            erreurSaisie("Veuillez saisir un identifiant et un mot de passe.");
            return;
        }
        statut("Connexion TLS et authentification sur " + hote + ":" + port + "...", GRIS);
        executer(() -> {
            client.connecter(hote, port, identifiant, motDePasse);
            return null;
        }, rien -> {
            SessionAuth s = client.getSession();
            if (s != null && !"CONSEILLER".equals(s.getRole()) && !s.getComptesAutorises().isEmpty()) {
                comboCompte.setSelectedItem(s.getComptesAutorises().get(0));
            }
            majEtatInterface();
            statut("✔ Connecté en TLS en tant que " + identifiant + " sur " + hote + ":" + port, VERT);
            actionConsulter();
        });
    }

    private void deconnecter() {
        statut("Déconnexion...", GRIS);
        executer(() -> {
            client.deconnecter();
            return null;
        }, rien -> {
            labelSolde.setText("—");
            modeleHistorique.setLignes(Collections.emptyList());
            titreHistorique.setText("Historique");
            majEtatInterface();
            statut("Déconnecté.", GRIS);
        });
    }

    /** Consulte le solde puis recharge l'historique du compte sélectionné. */
    private void actionConsulter() {
        final String compte = lireCompte(comboCompte);
        if (compte == null) {
            return;
        }
        executer(() -> releve(compte, () -> client.consulterSolde(compte)),
                r -> afficher(compte, r, "Solde du compte " + compte + " actualisé"));
    }

    /** Recharge le compte affiché sans remplacer le message de la barre de statut. */
    private void rafraichirCompte() {
        final String compte = lireCompte(comboCompte);
        if (compte == null) {
            return;
        }
        executer(() -> releve(compte, () -> client.consulterSolde(compte)), r -> afficher(compte, r, null));
    }

    private void actionDeposer() {
        final String compte = lireCompte(comboCompte);
        final Double montant = lireMontant(champMontant);
        if (compte == null || montant == null) {
            return;
        }
        executer(() -> releve(compte, () -> client.deposer(compte, montant)),
                r -> {
                    champMontant.setText("");
                    afficher(compte, r, "Dépôt de " + formater(montant) + " FCFA effectué sur " + compte);
                });
    }

    private void actionRetirer() {
        final String compte = lireCompte(comboCompte);
        final Double montant = lireMontant(champMontant);
        if (compte == null || montant == null) {
            return;
        }
        executer(() -> releve(compte, () -> client.retirer(compte, montant)),
                r -> {
                    champMontant.setText("");
                    afficher(compte, r, "Retrait de " + formater(montant) + " FCFA effectué sur " + compte);
                });
    }

    private void actionVirer() {
        final String source = lireCompte(comboCompte);
        final String destination = lireCompte(comboDestination);
        final Double montant = lireMontant(champMontantVirement);
        if (source == null || destination == null || montant == null) {
            return;
        }
        executer(() -> releve(source, () -> {
                    client.virer(source, destination, montant);
                    return null; // pas de nouveau solde renvoyé : on le relira juste après
                }),
                r -> {
                    champMontantVirement.setText("");
                    afficher(source, r, "Virement de " + formater(montant) + " FCFA : " + source + " → " + destination);
                });
    }

    // ================================================================== appels distants (hors EDT)

    /** Résultat d'une opération : nouveau solde, historique à jour, durée de l'appel principal. */
    private record Releve(double solde, List<Transaction> historique, long dureeMs) {
    }

    @FunctionalInterface
    private interface OperationBancaire {
        /** @return le nouveau solde, ou null s'il faut le relire. */
        Double executer() throws BanqueClientException;
    }

    /** Exécute l'opération (chronométrée), puis relit solde et historique pour rafraîchir l'écran. */
    private Releve releve(String compte, OperationBancaire operation) throws BanqueClientException {
        long debut = System.nanoTime();
        Double solde = operation.executer();
        long duree = (System.nanoTime() - debut) / 1_000_000;
        if (solde == null) {
            solde = client.consulterSolde(compte);
        }
        return new Releve(solde, client.listerHistorique(compte), duree);
    }

    /** Lance une tâche réseau dans un SwingWorker et rappelle {@code succes} sur le thread Swing. */
    private <T> void executer(Callable<T> tache, Consumer<T> succes) {
        enCours = true;
        majEtatInterface();
        new SwingWorker<T, Void>() {
            @Override
            protected T doInBackground() throws Exception {
                return tache.call();
            }

            @Override
            protected void done() {
                enCours = false;
                try {
                    T resultat = get();
                    majEtatInterface();
                    succes.accept(resultat);
                } catch (ExecutionException e) {
                    majEtatInterface();
                    traiterErreur(e.getCause());
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
        }.execute();
    }

    // ================================================================== affichage

    private void afficher(String compte, Releve r, String message) {
        labelSolde.setText(formater(r.solde()) + " FCFA");
        modeleHistorique.setLignes(r.historique());
        titreHistorique.setText("Compte " + compte + " — " + r.historique().size() + " transaction(s)");
        if (message != null) {
            statut("✔ " + message + "   (appel RMI : " + r.dureeMs() + " ms)", VERT);
        }
    }

    private void traiterErreur(Throwable erreur) {
        if (erreur instanceof BanqueClientException) {
            BanqueClientException e = (BanqueClientException) erreur;
            if (e.estErreurReseau()) {
                majEtatInterface();
                statut("✖ " + e.getMessage(), ROUGE);
                JOptionPane.showMessageDialog(this, e.getMessage(), "Erreur réseau", JOptionPane.ERROR_MESSAGE);
            } else {
                statut("✖ Opération refusée : " + e.getMessage(), ROUGE);
                JOptionPane.showMessageDialog(this, e.getMessage(), "Opération refusée", JOptionPane.WARNING_MESSAGE);
            }
        } else {
            statut("✖ Erreur inattendue : " + erreur, ROUGE);
            JOptionPane.showMessageDialog(this, String.valueOf(erreur), "Erreur inattendue", JOptionPane.ERROR_MESSAGE);
        }
    }

    private void majEtatInterface() {
        boolean connecte = client.estConnecte();
        boolean actif = connecte && !enCours && !testEnCours;
        SessionAuth s = client.getSession();

        if (connecte && s != null) {
            String portee = "CONSEILLER".equals(s.getRole())
                    ? "Tous les comptes" : String.join(", ", s.getComptesAutorises());
            voyant.setText("● TLS actif — " + s.getIdentifiant() + " (" + portee + ")");
        } else {
            voyant.setText("● Déconnecté (TLS)");
        }
        voyant.setForeground(connecte ? VERT : ROUGE);
        boutonConnexion.setText(connecte ? "Se déconnecter" : "Se connecter");
        boutonConnexion.setEnabled(!enCours && !testEnCours);
        champHote.setEnabled(!connecte && !enCours && !testEnCours);
        champPort.setEnabled(!connecte && !enCours && !testEnCours);
        comboProfil.setEnabled(!connecte && !enCours && !testEnCours);
        champUtilisateur.setEnabled(!connecte && !enCours && !testEnCours);
        champMotDePasse.setEnabled(!connecte && !enCours && !testEnCours);
        panneauPerformance.majDisponibilite(connecte && !enCours);

        for (JButton b : new JButton[]{boutonSolde, boutonDepot, boutonRetrait, boutonVirement, boutonHistorique}) {
            b.setEnabled(actif);
        }
        setCursor(enCours ? Cursor.getPredefinedCursor(Cursor.WAIT_CURSOR) : Cursor.getDefaultCursor());
    }

    private void statut(String message, Color couleur) {
        barreStatut.setText(message);
        barreStatut.setForeground(couleur);
    }

    // ================================================================== saisie et formatage

    /** @return le numéro de compte saisi (normalisé), ou null si vide (message affiché). */
    private String lireCompte(JComboBox<String> combo) {
        Object saisie = combo.getEditor().getItem();
        String compte = saisie == null ? "" : saisie.toString().trim().toUpperCase();
        if (compte.isEmpty()) {
            erreurSaisie("Veuillez saisir un numéro de compte.");
            return null;
        }
        return compte;
    }

    /** @return le montant saisi (> 0), ou null si invalide (message affiché). */
    private Double lireMontant(JTextField champ) {
        String texte = champ.getText().trim().replace(" ", "").replace("\u00A0", "").replace("\u202F", "")
                .replace(',', '.');
        try {
            double montant = Double.parseDouble(texte);
            if (Double.isNaN(montant) || Double.isInfinite(montant) || montant <= 0) {
                throw new NumberFormatException();
            }
            return montant;
        } catch (NumberFormatException e) {
            erreurSaisie("Montant invalide : saisissez un nombre strictement positif (ex. 25000).");
            champ.requestFocusInWindow();
            return null;
        }
    }

    private void erreurSaisie(String message) {
        statut("✖ " + message, ROUGE);
        JOptionPane.showMessageDialog(this, message, "Saisie incorrecte", JOptionPane.WARNING_MESSAGE);
    }

    private static String formater(double montant) {
        return FORMAT_MONTANT.format(montant);
    }

    private static boolean estCredit(Transaction t) {
        return "DEPOT".equals(t.getType()) || "VIREMENT_RECU".equals(t.getType());
    }

    // ================================================================== modèle du tableau

    private static class ModeleHistorique extends AbstractTableModel {
        private static final long serialVersionUID = 1L;
        private static final String[] COLONNES = {"Date et heure", "Type", "Montant (FCFA)", "Détails", "Référence"};

        private List<Transaction> lignes = new ArrayList<>();

        /** Affiche les transactions les plus récentes en premier. */
        void setLignes(List<Transaction> transactions) {
            List<Transaction> copie = new ArrayList<>(transactions);
            Collections.reverse(copie);
            lignes = copie;
            fireTableDataChanged();
        }

        Transaction getLigne(int index) {
            return lignes.get(index);
        }

        @Override
        public int getRowCount() {
            return lignes.size();
        }

        @Override
        public int getColumnCount() {
            return COLONNES.length;
        }

        @Override
        public String getColumnName(int colonne) {
            return COLONNES[colonne];
        }

        @Override
        public Object getValueAt(int ligne, int colonne) {
            Transaction t = lignes.get(ligne);
            switch (colonne) {
                case 0:
                    return t.getDateHeure();
                case 1:
                    return libelleType(t.getType());
                case 2:
                    return (estCredit(t) ? "+ " : "− ") + formater(t.getMontant());
                case 3:
                    return t.getDetails();
                default:
                    return t.getId();
            }
        }

        private static String libelleType(String type) {
            switch (type) {
                case "DEPOT":
                    return "Dépôt";
                case "RETRAIT":
                    return "Retrait";
                case "VIREMENT_EMIS":
                    return "Virement émis";
                case "VIREMENT_RECU":
                    return "Virement reçu";
                default:
                    return type;
            }
        }
    }

    // ================================================================== point d'entrée

    public static void main(String[] args) {
        final String hote = args.length > 0 ? args[0] : "localhost";
        final String port = args.length > 1 ? args[1] : "1099";
        SwingUtilities.invokeLater(() -> {
            try {
                for (UIManager.LookAndFeelInfo info : UIManager.getInstalledLookAndFeels()) {
                    if ("Nimbus".equals(info.getName())) {
                        UIManager.setLookAndFeel(info.getClassName());
                        // Barre de progression dans le bleu de l'application (orange par défaut dans Nimbus).
                        UIManager.put("nimbusOrange", new Color(0x2F6DB0));
                        break;
                    }
                }
            } catch (Exception ignore) {
                // on garde le look par défaut
            }
            new BanqueGUI(hote, port).setVisible(true);
        });
    }
}
