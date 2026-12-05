package com.banque.client;

import com.banque.model.SessionAuth;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JFileChooser;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JProgressBar;
import javax.swing.JScrollPane;
import javax.swing.JSpinner;
import javax.swing.JTable;
import javax.swing.SpinnerNumberModel;
import javax.swing.SwingConstants;
import javax.swing.SwingWorker;
import javax.swing.border.TitledBorder;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Insets;
import java.awt.RenderingHints;
import java.io.File;
import java.io.IOException;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.text.ParseException;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutionException;
import java.util.function.Supplier;

/**
 * Onglet « Performance » de l'interface graphique : lance N appels RMI par opération et affiche
 * en direct le temps moyen, la médiane, le P95, etc.
 *
 * Le protocole est identique à celui de {@link BenchmarkClient} pour que les chiffres restent
 * comparables : historique de CPT-003 amené à 20 transactions, 100 appels d'échauffement non
 * mesurés, puis N appels chronométrés individuellement avec System.nanoTime() pour chaque opération.
 *
 * Les mesures tournent dans un SwingWorker ; l'écran est rafraîchi toutes les 50 ms au plus,
 * en dehors de la fenêtre chronométrée de chaque appel.
 */
class PanneauPerformance extends JPanel {
    private static final long serialVersionUID = 1L;

    static final String[] OPERATIONS = {"consulterSolde", "deposer", "retirer", "virer", "listerHistorique"};
    private static final int ECHAUFFEMENT = 100;
    private static final int TAILLE_HISTORIQUE_REFERENCE = 20;
    private static final long INTERVALLE_RAFRAICHISSEMENT_NS = 50_000_000L;
    private static final String PROTOCOLE = "Protocole : " + ECHAUFFEMENT + " appels d'échauffement non mesurés, "
            + "puis N appels chronométrés pour chacune des 5 opérations.";

    private static final Color BLEU = new Color(0x1F4E79);
    private static final Color BLEU_CLAIR = new Color(0x4F86C6);
    private static final Color PISTE = new Color(0xF1F4F8);
    private static final Color TEXTE = new Color(0x1F2937);
    private static final Color GRIS = new Color(0x5F6368);
    private static final Color VERT = new Color(0x2E7D32);
    private static final Color AMBRE = new Color(0x8A5A00);
    private static final Color FOND_LIGNE_EN_COURS = new Color(0xE3EEF9);

    /** Liaison avec la fenêtre principale. */
    interface Ecouteur {
        void testDemarre();

        void testTermine();

        void erreur(Throwable erreur);

        void statut(String message, Color couleur);
    }

    @FunctionalInterface
    private interface Appel {
        void executer() throws BanqueClientException;
    }

    /** Message publié par le thread de mesure vers le thread Swing. */
    private interface Evenement {
    }

    private record Etape(String message) implements Evenement {
    }

    /** Statistiques d'une opération à un instant donné (instantané immuable). */
    private record Mesure(int index, int effectues, int total, double moyenne, double mediane, double min,
                          double p95, double max, double ecartType) implements Evenement {
        double debit() {
            return moyenne > 0 ? 1000.0 / moyenne : 0;
        }
    }

    private final ClientBanque client;
    private final Supplier<String> hote;
    private final Ecouteur ecouteur;

    private final JSpinner spinnerAppels = new JSpinner(new SpinnerNumberModel(1000, 10, 100_000, 100));
    private final JButton boutonLancer = new JButton("Lancer le test");
    private final JButton boutonArreter = new JButton("Arrêter");
    private final JButton boutonExporter = new JButton("Exporter en CSV");
    private final JProgressBar barreProgression = new JProgressBar(0, 1000);
    private final JLabel labelEtape = new JLabel(PROTOCOLE);
    private final JLabel labelOperation = new JLabel("Aucun test en cours");
    private final JLabel labelMoyenne = new JLabel("—");
    private final JLabel labelCompteur = new JLabel(" ");

    private final Mesure[] dernieres = new Mesure[OPERATIONS.length];
    private final ModeleResultats modele = new ModeleResultats();
    private final Graphique graphique = new Graphique();

    private SwingWorker<Void, Evenement> travail;
    private boolean disponible;
    private boolean resultatsComplets;
    private int indexEnCours = -1;
    private int nbAppelsTest;
    private String scenarioTest = "local";
    private volatile String avertissement;

    PanneauPerformance(ClientBanque client, Supplier<String> hote, Ecouteur ecouteur) {
        super(new BorderLayout(8, 8));
        this.client = client;
        this.hote = hote;
        this.ecouteur = ecouteur;
        setBorder(BorderFactory.createEmptyBorder(8, 4, 4, 4));

        add(construireEntete(), BorderLayout.NORTH);

        JPanel centre = new JPanel(new BorderLayout(10, 10));
        JPanel direct = new JPanel(new BorderLayout(10, 0));
        direct.add(construireLecture(), BorderLayout.WEST);
        graphique.setBorder(titre("Temps moyen par opération (ms)"));
        direct.add(graphique, BorderLayout.CENTER);
        direct.setPreferredSize(new Dimension(0, 170));
        centre.add(direct, BorderLayout.NORTH);
        centre.add(construireTableau(), BorderLayout.CENTER);
        add(centre, BorderLayout.CENTER);

        boutonLancer.addActionListener(e -> lancer());
        boutonArreter.addActionListener(e -> arreter());
        boutonExporter.addActionListener(e -> exporter());
        majBoutons();
    }

    // ================================================================== construction

    private JPanel construireEntete() {
        JPanel entete = new JPanel();
        entete.setLayout(new BoxLayout(entete, BoxLayout.Y_AXIS));

        JPanel controles = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 4));
        controles.setBorder(titre("Paramètres du test"));
        controles.add(new JLabel("Appels par opération :"));
        ((JSpinner.DefaultEditor) spinnerAppels.getEditor()).getTextField().setColumns(6);
        controles.add(spinnerAppels);
        controles.add(Box.createHorizontalStrut(6));
        boutonLancer.setFont(boutonLancer.getFont().deriveFont(Font.BOLD));
        boutonLancer.setToolTipText("<html>" + PROTOCOLE + "<br>Solde, dépôt et retrait de 1 FCFA sur CPT-001, "
                + "virement de 1 FCFA de CPT-001 vers CPT-002, historique de CPT-003 (20 transactions).</html>");
        controles.add(boutonLancer);
        controles.add(boutonArreter);
        controles.add(boutonExporter);
        controles.setAlignmentX(LEFT_ALIGNMENT);
        entete.add(controles);

        JPanel progression = new JPanel(new BorderLayout(0, 4));
        progression.setBorder(BorderFactory.createEmptyBorder(6, 4, 0, 4));
        labelEtape.setForeground(TEXTE);
        progression.add(labelEtape, BorderLayout.NORTH);
        barreProgression.setStringPainted(true);
        barreProgression.setString("0 %");
        progression.add(barreProgression, BorderLayout.CENTER);
        progression.setAlignmentX(LEFT_ALIGNMENT);
        entete.add(progression);
        return entete;
    }

    private JPanel construireLecture() {
        JPanel lecture = new JPanel();
        lecture.setLayout(new BoxLayout(lecture, BoxLayout.Y_AXIS));
        lecture.setBorder(BorderFactory.createCompoundBorder(titre("Moyenne en direct"),
                BorderFactory.createEmptyBorder(10, 14, 10, 14)));

        labelOperation.setFont(labelOperation.getFont().deriveFont(Font.BOLD, 16f));
        labelOperation.setForeground(TEXTE);
        labelMoyenne.setFont(labelMoyenne.getFont().deriveFont(Font.BOLD, 44f));
        labelMoyenne.setForeground(BLEU);
        labelCompteur.setFont(labelCompteur.getFont().deriveFont(14f));
        labelCompteur.setForeground(GRIS);

        lecture.add(labelOperation);
        lecture.add(Box.createVerticalStrut(10));
        lecture.add(labelMoyenne);
        lecture.add(Box.createVerticalStrut(6));
        lecture.add(labelCompteur);
        lecture.add(Box.createVerticalGlue());
        lecture.setPreferredSize(new Dimension(330, 0));
        return lecture;
    }

    private JScrollPane construireTableau() {
        JTable table = new JTable(modele);
        table.setRowHeight(24);
        table.setFillsViewportHeight(true);
        table.getTableHeader().setReorderingAllowed(false);
        table.setRowSelectionAllowed(false);
        table.setFocusable(false);
        table.getColumnModel().getColumn(0).setPreferredWidth(150);

        DefaultTableCellRenderer rendu = new DefaultTableCellRenderer() {
            private static final long serialVersionUID = 1L;

            @Override
            public Component getTableCellRendererComponent(JTable t, Object valeur, boolean selection,
                                                           boolean focus, int ligne, int colonne) {
                super.getTableCellRendererComponent(t, valeur, false, false, ligne, colonne);
                setHorizontalAlignment(colonne == 0 ? SwingConstants.LEFT : SwingConstants.RIGHT);
                setFont(t.getFont().deriveFont(colonne == 2 ? Font.BOLD : Font.PLAIN));
                setForeground(colonne == 2 ? BLEU : TEXTE);
                setBackground(ligne == indexEnCours ? FOND_LIGNE_EN_COURS : t.getBackground());
                return this;
            }
        };
        for (int i = 0; i < table.getColumnCount(); i++) {
            table.getColumnModel().getColumn(i).setCellRenderer(rendu);
        }
        JScrollPane defilement = new JScrollPane(table);
        defilement.setBorder(BorderFactory.createCompoundBorder(titre("Résultats détaillés"),
                defilement.getBorder()));
        return defilement;
    }

    private static TitledBorder titre(String texte) {
        TitledBorder b = BorderFactory.createTitledBorder(texte);
        b.setTitleFont(b.getTitleFont() != null ? b.getTitleFont().deriveFont(Font.BOLD) : null);
        return b;
    }

    // ================================================================== état

    /** Appelé par la fenêtre principale : connecté et aucune autre opération en cours. */
    void majDisponibilite(boolean connecteEtLibre) {
        disponible = connecteEtLibre;
        majBoutons();
    }

    boolean estEnCours() {
        return travail != null;
    }

    private void majBoutons() {
        boolean enCours = travail != null;
        boutonLancer.setEnabled(disponible && !enCours);
        boutonArreter.setEnabled(enCours);
        spinnerAppels.setEnabled(!enCours);
        boutonExporter.setEnabled(!enCours && resultatsComplets);
    }

    private void reinitialiser() {
        Arrays.fill(dernieres, null);
        indexEnCours = -1;
        resultatsComplets = false;
        avertissement = null;
        modele.fireTableDataChanged();
        graphique.repaint();
        labelOperation.setText("Préparation");
        labelMoyenne.setText("—");
        labelCompteur.setText(" ");
        barreProgression.setValue(0);
        barreProgression.setString("0 %");
    }

    // ================================================================== test

    private void lancer() {
        if (travail != null || !client.estConnecte()) {
            return;
        }
        SessionAuth s = client.getSession();
        if (s != null && (!s.peutAcceder("CPT-001") || !s.peutAcceder("CPT-002") || !s.peutAcceder("CPT-003"))) {
            JOptionPane.showMessageDialog(this,
                    "Le protocole de benchmark sollicite CPT-001, CPT-002 et CPT-003.\n"
                            + "Connectez-vous avec le profil « conseiller » pour lancer les 1 000 appels.",
                    "Profil restreint", JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        try {
            spinnerAppels.commitEdit();
        } catch (ParseException e) {
            // valeur invalide : le spinner garde la dernière valeur correcte
        }
        nbAppelsTest = (Integer) spinnerAppels.getValue();
        scenarioTest = estLocal(hote.get()) ? "local" : "distant";
        reinitialiser();

        final int n = nbAppelsTest;
        final Appel[] appels = {
                () -> client.consulterSolde("CPT-001"),
                () -> client.deposer("CPT-001", 1),
                () -> client.retirer("CPT-001", 1),
                () -> client.virer("CPT-001", "CPT-002", 1),
                () -> client.listerHistorique("CPT-003")
        };

        travail = new SwingWorker<>() {
            @Override
            protected Void doInBackground() throws Exception {
                publish(new Etape("Préparation de l'historique de référence de CPT-003..."));
                int taille = client.listerHistorique("CPT-003").size();
                for (int i = taille; i < TAILLE_HISTORIQUE_REFERENCE && !isCancelled(); i++) {
                    client.deposer("CPT-003", 1);
                }
                taille = client.listerHistorique("CPT-003").size();
                if (taille > TAILLE_HISTORIQUE_REFERENCE) {
                    avertissement = "Le serveur n'a pas été redémarré avant le test (historique de CPT-003 : "
                            + taille + " transactions au lieu de " + TAILLE_HISTORIQUE_REFERENCE
                            + "). Redémarrez-le pour des mesures comparables.";
                }

                publish(new Etape("Échauffement : " + ECHAUFFEMENT + " appels non mesurés..."));
                for (int i = 0; i < ECHAUFFEMENT && !isCancelled(); i++) {
                    client.consulterSolde("CPT-001");
                }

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
                return null;
            }

            @Override
            protected void process(List<Evenement> evenements) {
                if (isCancelled()) {
                    return;
                }
                for (Evenement e : evenements) {
                    if (e instanceof Etape etape) {
                        labelEtape.setText(etape.message());
                        labelEtape.setForeground(TEXTE);
                        barreProgression.setIndeterminate(true);
                        barreProgression.setString(etape.message().startsWith("Échauffement")
                                ? "Échauffement" : "Préparation");
                    } else if (e instanceof Mesure m) {
                        appliquer(m);
                    }
                }
                modele.fireTableDataChanged();
                graphique.repaint();
            }

            @Override
            protected void done() {
                travail = null;
                barreProgression.setIndeterminate(false);
                if (isCancelled()) {
                    indexEnCours = -1;
                    labelEtape.setText("Test arrêté. Les valeurs affichées portent sur les appels déjà effectués.");
                    labelEtape.setForeground(AMBRE);
                    barreProgression.setString("Arrêté");
                    ecouteur.statut("Test de performance arrêté.", GRIS);
                    terminer();
                    return;
                }
                try {
                    get();
                    terminerAvecSucces();
                } catch (ExecutionException e) {
                    indexEnCours = -1;
                    labelEtape.setText("Test interrompu par une erreur.");
                    labelEtape.setForeground(new Color(0xC62828));
                    barreProgression.setString("Interrompu");
                    terminer();
                    ecouteur.erreur(e.getCause());
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
        };

        ecouteur.testDemarre();
        ecouteur.statut("Test de performance en cours : " + formaterEntier(n) + " appels par opération...", GRIS);
        majBoutons();
        travail.execute();
    }

    private void arreter() {
        if (travail != null) {
            travail.cancel(false);
        }
    }

    private void terminer() {
        modele.fireTableDataChanged();
        graphique.repaint();
        majBoutons();
        ecouteur.testTermine();
    }

    private void terminerAvecSucces() {
        indexEnCours = -1;
        resultatsComplets = true;

        double somme = 0;
        for (Mesure m : dernieres) {
            somme += m.moyenne();
        }
        int total = OPERATIONS.length * nbAppelsTest;
        labelOperation.setText("Moyenne sur les " + OPERATIONS.length + " opérations");
        labelMoyenne.setText(ms(somme / OPERATIONS.length));
        labelCompteur.setText(formaterEntier(total) + " appels mesurés");
        barreProgression.setValue(barreProgression.getMaximum());
        barreProgression.setString("100 %");

        if (avertissement != null) {
            labelEtape.setText("Test terminé. Attention : " + avertissement);
            labelEtape.setForeground(AMBRE);
        } else {
            labelEtape.setText("Test terminé : " + formaterEntier(nbAppelsTest) + " appels par opération ("
                    + scenarioTest + ", " + hote.get() + ").");
            labelEtape.setForeground(VERT);
        }
        ecouteur.statut("✔ Test de performance terminé : moyenne de " + ms(somme / OPERATIONS.length)
                + " sur " + formaterEntier(total) + " appels RMI.", VERT);
        terminer();
    }

    /** Met à jour la lecture en direct et la progression (thread Swing). */
    private void appliquer(Mesure m) {
        dernieres[m.index()] = m;
        indexEnCours = m.index();
        barreProgression.setIndeterminate(false);

        long fait = (long) m.index() * m.total() + m.effectues();
        long total = (long) OPERATIONS.length * m.total();
        int pourMille = (int) (fait * 1000 / total);
        barreProgression.setValue(pourMille);
        barreProgression.setString((pourMille / 10) + " %");

        labelEtape.setText("Mesure de " + OPERATIONS[m.index()] + " (opération " + (m.index() + 1) + " sur "
                + OPERATIONS.length + ")");
        labelEtape.setForeground(TEXTE);
        labelOperation.setText(OPERATIONS[m.index()]);
        labelMoyenne.setText(ms(m.moyenne()));
        labelCompteur.setText(formaterEntier(m.effectues()) + " / " + formaterEntier(m.total()) + " appels");
    }

    /** Mêmes formules que BenchmarkClient (écart-type de population, P95 par rang). */
    private static Mesure calculer(int index, double[] durees, int effectues, int total) {
        double[] t = Arrays.copyOf(durees, effectues);
        Arrays.sort(t);
        double somme = 0;
        for (double d : t) {
            somme += d;
        }
        double moyenne = somme / effectues;
        double variance = 0;
        for (double d : t) {
            variance += (d - moyenne) * (d - moyenne);
        }
        double mediane = effectues % 2 == 1 ? t[effectues / 2] : (t[effectues / 2 - 1] + t[effectues / 2]) / 2.0;
        int rangP95 = Math.max(0, Math.min(effectues - 1, (int) Math.ceil(0.95 * effectues) - 1));
        return new Mesure(index, effectues, total, moyenne, mediane, t[0], t[rangP95], t[effectues - 1],
                Math.sqrt(variance / effectues));
    }

    // ================================================================== export CSV

    private void exporter() {
        if (!resultatsComplets) {
            return;
        }
        JFileChooser choix = new JFileChooser(new File(System.getProperty("user.dir")));
        choix.setDialogTitle("Enregistrer les résultats");
        choix.setSelectedFile(new File("resultats-rmi-" + scenarioTest + ".csv"));
        if (choix.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        File fichier = choix.getSelectedFile();
        try (PrintWriter out = new PrintWriter(fichier, StandardCharsets.UTF_8)) {
            out.print('\uFEFF'); // BOM : Excel lit correctement les accents
            out.println("technologie;scenario;operation;nb_appels;moyenne_ms;mediane_ms;min_ms;p95_ms;max_ms;"
                    + "ecart_type_ms;debit_appels_s");
            for (Mesure m : dernieres) {
                out.println(String.format(Locale.FRANCE, "RMI;%s;%s;%d;%.3f;%.3f;%.3f;%.3f;%.3f;%.3f;%.0f",
                        scenarioTest, OPERATIONS[m.index()], m.effectues(), m.moyenne(), m.mediane(), m.min(),
                        m.p95(), m.max(), m.ecartType(), m.debit()));
            }
            ecouteur.statut("✔ Résultats enregistrés dans " + fichier.getAbsolutePath(), VERT);
        } catch (IOException e) {
            JOptionPane.showMessageDialog(this, "Impossible d'écrire le fichier : " + e.getMessage(),
                    "Export impossible", JOptionPane.ERROR_MESSAGE);
        }
    }

    // ================================================================== formatage

    private static String ms(double valeur) {
        return String.format(Locale.FRANCE, "%.3f ms", valeur);
    }

    private static String nombre(double valeur) {
        return String.format(Locale.FRANCE, "%.3f", valeur);
    }

    private static String formaterEntier(long valeur) {
        return String.format(Locale.FRANCE, "%,d", valeur).replace('\u202F', ' ').replace('\u00A0', ' ');
    }

    private static boolean estLocal(String hote) {
        return "localhost".equalsIgnoreCase(hote) || hote.startsWith("127.") || "::1".equals(hote);
    }

    // ================================================================== tableau des résultats

    private class ModeleResultats extends AbstractTableModel {
        private static final long serialVersionUID = 1L;
        private final String[] colonnes = {"Opération", "Appels", "Moyenne (ms)", "Médiane (ms)", "Min (ms)",
                "P95 (ms)", "Max (ms)", "Écart-type (ms)", "Débit (appels/s)"};

        @Override
        public int getRowCount() {
            return OPERATIONS.length;
        }

        @Override
        public int getColumnCount() {
            return colonnes.length;
        }

        @Override
        public String getColumnName(int colonne) {
            return colonnes[colonne];
        }

        @Override
        public Object getValueAt(int ligne, int colonne) {
            if (colonne == 0) {
                return OPERATIONS[ligne];
            }
            Mesure m = dernieres[ligne];
            if (m == null) {
                return "—";
            }
            switch (colonne) {
                case 1:
                    return formaterEntier(m.effectues()) + " / " + formaterEntier(m.total());
                case 2:
                    return nombre(m.moyenne());
                case 3:
                    return nombre(m.mediane());
                case 4:
                    return nombre(m.min());
                case 5:
                    return nombre(m.p95());
                case 6:
                    return nombre(m.max());
                case 7:
                    return nombre(m.ecartType());
                default:
                    return formaterEntier(Math.round(m.debit()));
            }
        }
    }

    // ================================================================== graphique en barres

    private class Graphique extends JPanel {
        private static final long serialVersionUID = 1L;

        Graphique() {
            setOpaque(false);
        }

        @Override
        protected void paintComponent(Graphics g0) {
            super.paintComponent(g0);
            Graphics2D g = (Graphics2D) g0.create();
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);

            Insets bord = getInsets();
            int x0 = bord.left + 12;
            int y0 = bord.top + 6;
            int largeur = getWidth() - bord.left - bord.right - 24;
            int hauteur = getHeight() - bord.top - bord.bottom - 12;

            Font police = getFont().deriveFont(13f);
            g.setFont(police);
            FontMetrics fm = g.getFontMetrics();

            double maxMoyenne = 0;
            for (Mesure m : dernieres) {
                if (m != null) {
                    maxMoyenne = Math.max(maxMoyenne, m.moyenne());
                }
            }

            int largeurEtiquette = 0;
            for (String op : OPERATIONS) {
                largeurEtiquette = Math.max(largeurEtiquette, fm.stringWidth(op));
            }
            largeurEtiquette += 14;
            int largeurValeur = fm.stringWidth("000,000 ms") + 12;
            int zone = Math.max(20, largeur - largeurEtiquette - largeurValeur);
            int pas = Math.max(1, hauteur / OPERATIONS.length);
            int hauteurBarre = Math.max(8, Math.min(24, pas - 10));

            for (int i = 0; i < OPERATIONS.length; i++) {
                int y = y0 + i * pas + (pas - hauteurBarre) / 2;
                int ligneTexte = y + (hauteurBarre + fm.getAscent() - fm.getDescent()) / 2;
                int xBarre = x0 + largeurEtiquette;

                g.setColor(TEXTE);
                g.drawString(OPERATIONS[i], x0, ligneTexte);
                if (maxMoyenne > 0) {
                    g.setColor(PISTE);
                    g.fillRoundRect(xBarre, y, zone, hauteurBarre, 6, 6);
                }

                Mesure m = dernieres[i];
                if (m != null && maxMoyenne > 0) {
                    int longueur = Math.max(3, (int) Math.round(zone * m.moyenne() / maxMoyenne));
                    g.setColor(i == indexEnCours ? BLEU_CLAIR : BLEU);
                    g.fillRoundRect(xBarre, y, longueur, hauteurBarre, 6, 6);
                    g.setColor(TEXTE);
                    g.drawString(ms(m.moyenne()), xBarre + zone + 10, ligneTexte);
                }
            }

            if (maxMoyenne <= 0) {
                String vide = "Les moyennes s'affichent ici pendant le test.";
                g.setColor(GRIS);
                g.drawString(vide, x0 + largeurEtiquette + (zone - fm.stringWidth(vide)) / 2,
                        y0 + hauteur / 2 + fm.getAscent() / 2);
            }
            g.dispose();
        }
    }
}
