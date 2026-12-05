package com.banque.security;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManagerFactory;
import javax.rmi.ssl.SslRMIClientSocketFactory;
import javax.rmi.ssl.SslRMIServerSocketFactory;
import java.io.IOException;
import java.io.InputStream;
import java.io.ObjectInputFilter;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.GeneralSecurityException;
import java.security.KeyStore;

/**
 * Configuration centralisée de la sécurité RMI :
 *  1. Chiffrement TLS/SSL sur le registre et l'objet distant.
 *  2. Délais de connexion et de réponse TCP sur les sockets TLS.
 *  3. Filtre de désérialisation Java (ObjectInputFilter) en liste blanche stricte.
 */
public final class SecuriteRMI {

    public static final String CHEMIN_KEYSTORE = "security/serveur-keystore.p12";
    public static final String CHEMIN_TRUSTSTORE = "security/client-truststore.p12";
    public static final String MOT_DE_PASSE_MAGASIN = "banque2026";
    public static final String[] PROTOCOLES_TLS = {"TLSv1.3", "TLSv1.2"};

    public static final int DELAI_CONNEXION_MS = 5_000;
    public static final int DELAI_REPONSE_MS = 15_000;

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

    private static volatile SSLContext contexteServeur;
    private static boolean filtreInstalle = false;

    private SecuriteRMI() {
    }

    /** Installe le filtre global de désérialisation JVM s'il n'est pas encore défini. */
    public static synchronized void installerFiltreDeserialisation() {
        if (filtreInstalle) {
            return;
        }
        if (ObjectInputFilter.Config.getSerialFilter() == null) {
            ObjectInputFilter.Config.setSerialFilter(creerFiltre());
        }
        filtreInstalle = true;
    }

    /** Construit une instance du filtre de désérialisation en liste blanche. */
    public static ObjectInputFilter creerFiltre() {
        return ObjectInputFilter.Config.createFilter(FILTRE_RMI);
    }

    /** Initialise le filtre, les délais TCP et le contexte TLS côté serveur. */
    public static synchronized void initialiserServeur() {
        installerFiltreDeserialisation();
        configurerDelaisTcp();
        if (contexteServeur != null) {
            return;
        }
        try {
            char[] mdp = MOT_DE_PASSE_MAGASIN.toCharArray();
            KeyStore ks = chargerMagasin(CHEMIN_KEYSTORE, mdp);
            KeyManagerFactory kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
            kmf.init(ks, mdp);

            KeyStore ts = chargerMagasin(CHEMIN_TRUSTSTORE, mdp);
            TrustManagerFactory tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
            tmf.init(ts);

            SSLContext ctx = SSLContext.getInstance("TLS");
            ctx.init(kmf.getKeyManagers(), tmf.getTrustManagers(), null);
            SSLContext.setDefault(ctx);
            contexteServeur = ctx;
        } catch (IOException | GeneralSecurityException e) {
            throw new IllegalStateException("Impossible d'initialiser le contexte TLS serveur : " + e.getMessage(), e);
        }
    }

    /** Initialise le filtre, les délais TCP et le TrustStore TLS côté client. */
    public static synchronized void initialiserClient() {
        installerFiltreDeserialisation();
        configurerDelaisTcp();
        if (System.getProperty("javax.net.ssl.trustStore") != null) {
            return;
        }
        try {
            char[] mdp = MOT_DE_PASSE_MAGASIN.toCharArray();
            KeyStore ts = chargerMagasin(CHEMIN_TRUSTSTORE, mdp);
            TrustManagerFactory tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
            tmf.init(ts);

            SSLContext ctx = SSLContext.getInstance("TLS");
            ctx.init(null, tmf.getTrustManagers(), null);
            SSLContext.setDefault(ctx);
        } catch (IOException | GeneralSecurityException e) {
            throw new IllegalStateException("Impossible d'initialiser le contexte TLS client : " + e.getMessage(), e);
        }
    }

    public static SslRMIServerSocketFactory creerFabriqueServeurTls() {
        if (contexteServeur == null) {
            initialiserServeur();
        }
        return new SslRMIServerSocketFactory(contexteServeur, null, PROTOCOLES_TLS, false);
    }

    public static FabriqueClientTls creerFabriqueClientTls() {
        return new FabriqueClientTls();
    }

    private static void configurerDelaisTcp() {
        System.setProperty("sun.rmi.transport.tcp.handshakeTimeout", String.valueOf(DELAI_CONNEXION_MS));
        System.setProperty("sun.rmi.transport.tcp.responseTimeout", String.valueOf(DELAI_REPONSE_MS));
    }

    private static KeyStore chargerMagasin(String cheminRelatif, char[] motDePasse)
            throws IOException, GeneralSecurityException {
        Path chemin = resoudreFichier(cheminRelatif);
        KeyStore ks = KeyStore.getInstance("PKCS12");
        try (InputStream in = Files.newInputStream(chemin)) {
            ks.load(in, motDePasse);
        }
        return ks;
    }

    private static Path resoudreFichier(String cheminRelatif) throws IOException {
        Path courant = Paths.get("").toAbsolutePath();
        for (int i = 0; i < 5 && courant != null; i++) {
            Path candidat = courant.resolve(cheminRelatif);
            if (Files.isRegularFile(candidat)) {
                return candidat;
            }
            courant = courant.getParent();
        }
        throw new IOException("Fichier de sécurité introuvable : " + cheminRelatif
                + " (lancez depuis la racine du projet Banque-rmi)");
    }

    /**
     * Fabrique cliente TLS appliquant les délais de connexion (5 s) et de réponse (15 s).
     * L'égalité par classe héritée de {@link SslRMIClientSocketFactory} permet à RMI de réutiliser
     * les connexions TLS en pool pendant les séries d'appels.
     */
    public static class FabriqueClientTls extends SslRMIClientSocketFactory {
        private static final long serialVersionUID = 1L;

        @Override
        public Socket createSocket(String hote, int port) throws IOException {
            Socket brute = new Socket();
            try {
                brute.connect(new InetSocketAddress(hote, port), DELAI_CONNEXION_MS);
                brute.setSoTimeout(DELAI_REPONSE_MS);
                SSLSocketFactory fabrique = (SSLSocketFactory) SSLSocketFactory.getDefault();
                SSLSocket tls = (SSLSocket) fabrique.createSocket(brute, hote, port, true);
                tls.setEnabledProtocols(PROTOCOLES_TLS);
                tls.startHandshake();
                return tls;
            } catch (IOException e) {
                try {
                    brute.close();
                } catch (IOException ignore) {
                    // fermeture silencieuse après échec de connexion ou poignée de main TLS
                }
                throw e;
            }
        }
    }
}
