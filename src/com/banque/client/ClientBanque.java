package com.banque.client;

import com.banque.model.Transaction;
import com.banque.rmi.BanqueService;
import com.banque.server.ServeurRMI;

import java.io.EOFException;
import java.io.IOException;
import java.net.ConnectException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.rmi.NoSuchObjectException;
import java.rmi.NotBoundException;
import java.rmi.RemoteException;
import java.rmi.ServerException;
import java.rmi.registry.LocateRegistry;
import java.rmi.registry.Registry;
import java.rmi.server.RMISocketFactory;
import java.util.List;

/**
 * Façade côté client autour du stub RMI {@link BanqueService}.
 *
 * Rôles :
 *  1. se connecter au registre (lookup) et conserver le stub ;
 *  2. exposer les 5 opérations du contrat ;
 *  3. traduire les exceptions RMI en {@link BanqueClientException} (métier ou réseau).
 *
 * Cette classe ne contient AUCUN code d'affichage : elle est utilisée par l'interface
 * graphique ({@link BanqueGUI}) et peut l'être par n'importe quel autre client.
 */
public class ClientBanque {

    public static final int DELAI_CONNEXION_MS = 5_000;
    public static final int DELAI_REPONSE_MS = 15_000;

    static {
        // Sans délai, une adresse IP injoignable bloque l'appelant pendant ~20 secondes.
        System.setProperty("sun.rmi.transport.tcp.handshakeTimeout", String.valueOf(DELAI_CONNEXION_MS));
        System.setProperty("sun.rmi.transport.tcp.responseTimeout", String.valueOf(DELAI_REPONSE_MS));
        try {
            RMISocketFactory.setSocketFactory(new RMISocketFactory() {
                @Override
                public Socket createSocket(String hote, int port) throws IOException {
                    Socket s = new Socket();
                    try {
                        s.connect(new InetSocketAddress(hote, port), DELAI_CONNEXION_MS);
                    } catch (IOException e) {
                        s.close();
                        throw e;
                    }
                    return s;
                }

                @Override
                public ServerSocket createServerSocket(int port) throws IOException {
                    return new ServerSocket(port);
                }
            });
        } catch (IOException | SecurityException e) {
            // Fabrique déjà installée : on garde le comportement par défaut.
        }
    }

    /** Un appel distant, pour pouvoir centraliser la gestion des exceptions. */
    @FunctionalInterface
    private interface AppelDistant<T> {
        T executer(BanqueService service) throws RemoteException;
    }

    private volatile BanqueService service;

    // ------------------------------------------------------------------ connexion

    public boolean estConnecte() {
        return service != null;
    }

    /** Se connecte au registre RMI de l'hôte et récupère le stub du service bancaire. */
    public synchronized void connecter(String hote, int port) throws BanqueClientException {
        service = null;
        try {
            Registry registre = LocateRegistry.getRegistry(hote, port);
            BanqueService stub = (BanqueService) registre.lookup(ServeurRMI.NOM_SERVICE);
            verifierLiaison(stub);
            service = stub;
        } catch (NotBoundException e) {
            throw new BanqueClientException(BanqueClientException.Type.RESEAU,
                    "Le service « " + ServeurRMI.NOM_SERVICE + " » n'est pas enregistré sur " + hote + ":" + port
                            + ". Le serveur est-il bien lancé ?", e);
        } catch (RemoteException e) {
            throw new BanqueClientException(BanqueClientException.Type.RESEAU, messageReseau(e), e);
        }
    }

    public synchronized void deconnecter() {
        service = null;
    }

    /**
     * Le lookup réussit même si le stub est inutilisable (ex. le serveur a annoncé une adresse
     * 127.0.0.1 inaccessible depuis une autre machine). On fait donc un aller-retour réel.
     * Un compte vide est refusé par le serveur avec une erreur métier : cela prouve qu'il répond.
     */
    private static void verifierLiaison(BanqueService stub) throws RemoteException {
        try {
            stub.consulterSolde("");
        } catch (ServerException reponseMetier) {
            // Le serveur a répondu : liaison OK.
        }
    }

    // ------------------------------------------------------------------ les 5 opérations

    public double consulterSolde(String compte) throws BanqueClientException {
        return appeler(s -> s.consulterSolde(compte));
    }

    /** @return le nouveau solde */
    public double deposer(String compte, double montant) throws BanqueClientException {
        return appeler(s -> s.deposer(compte, montant));
    }

    /** @return le nouveau solde */
    public double retirer(String compte, double montant) throws BanqueClientException {
        return appeler(s -> s.retirer(compte, montant));
    }

    public boolean virer(String source, String destination, double montant) throws BanqueClientException {
        return appeler(s -> s.virer(source, destination, montant));
    }

    public List<Transaction> listerHistorique(String compte) throws BanqueClientException {
        return appeler(s -> s.listerHistorique(compte));
    }

    // ------------------------------------------------------------------ gestion des erreurs

    private <T> T appeler(AppelDistant<T> appel) throws BanqueClientException {
        BanqueService stub = service;
        if (stub == null) {
            throw new BanqueClientException(BanqueClientException.Type.RESEAU,
                    "Vous n'êtes pas connecté au serveur.", null);
        }
        try {
            return appel.executer(stub);
        } catch (RemoteException e) {
            throw traduire(e);
        }
    }

    /**
     * Le serveur signale ses erreurs métier par une RemoteException ; RMI la transporte jusqu'au
     * client enveloppée dans une ServerException. Toute autre RemoteException (ConnectException,
     * NoSuchObjectException, UnmarshalException...) est une vraie panne de communication.
     */
    private BanqueClientException traduire(RemoteException e) {
        if (e instanceof ServerException) {
            Throwable cause = e.getCause();
            String message = (cause != null && cause.getMessage() != null) ? cause.getMessage() : e.getMessage();
            return new BanqueClientException(BanqueClientException.Type.METIER, message, e);
        }
        service = null; // le stub n'est plus fiable : l'interface repassera en "déconnecté"
        return new BanqueClientException(BanqueClientException.Type.RESEAU, messageReseau(e), e);
    }

    private static String messageReseau(Throwable e) {
        if (e instanceof NoSuchObjectException) {
            return "Le serveur a été redémarré ou l'objet distant n'existe plus. Reconnectez-vous.";
        }
        Throwable racine = e;
        while (racine.getCause() != null && racine.getCause() != racine) {
            racine = racine.getCause();
        }
        if (racine instanceof UnknownHostException) {
            return "Hôte inconnu : " + racine.getMessage();
        }
        if (racine instanceof ConnectException) {
            return "Connexion refusée : le serveur est arrêté, le port est incorrect ou un pare-feu bloque l'accès.";
        }
        if (racine instanceof SocketTimeoutException) {
            return "Délai dépassé : le serveur ne répond pas.";
        }
        if (racine instanceof EOFException) {
            return "La connexion avec le serveur a été interrompue.";
        }
        String detail = racine.getMessage() != null ? " (" + racine.getMessage() + ")" : "";
        return "Erreur réseau : " + racine.getClass().getSimpleName() + detail;
    }
}
