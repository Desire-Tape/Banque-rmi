package com.banque.client;

import com.banque.model.SessionAuth;
import com.banque.model.Transaction;
import com.banque.rmi.BanqueService;
import com.banque.security.SecuriteRMI;
import com.banque.server.ServeurRMI;

import javax.net.ssl.SSLException;
import java.io.EOFException;
import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.rmi.NoSuchObjectException;
import java.rmi.NotBoundException;
import java.rmi.RemoteException;
import java.rmi.ServerException;
import java.rmi.registry.LocateRegistry;
import java.rmi.registry.Registry;
import java.util.List;

/**
 * Façade côté client autour du stub RMI {@link BanqueService}.
 *
 * Rôles :
 *  1. se connecter au registre TLS (lookup) et s'authentifier auprès du serveur ;
 *  2. exposer les 5 opérations du contrat avec le jeton de session ;
 *  3. traduire les exceptions RMI/TLS en {@link BanqueClientException} (métier ou réseau).
 *
 * Cette classe ne contient AUCUN code d'affichage : elle est utilisée par l'interface
 * graphique ({@link BanqueGUI}) et peut l'être par n'importe quel autre client.
 */
public class ClientBanque {

    static {
        SecuriteRMI.initialiserClient();
    }

    /** Un appel distant, pour pouvoir centraliser la gestion des exceptions. */
    @FunctionalInterface
    private interface AppelDistant<T> {
        T executer(BanqueService service, String jeton) throws RemoteException;
    }

    private volatile BanqueService service;
    private volatile SessionAuth session;

    // ------------------------------------------------------------------ connexion

    public boolean estConnecte() {
        return service != null && session != null;
    }

    public SessionAuth getSession() {
        return session;
    }

    /** Se connecte au registre TLS de l'hôte, récupère le stub et authentifie l'utilisateur. */
    public synchronized void connecter(String hote, int port, String identifiant, String motDePasse)
            throws BanqueClientException {
        service = null;
        session = null;
        try {
            Registry registre = LocateRegistry.getRegistry(hote, port, SecuriteRMI.creerFabriqueClientTls());
            BanqueService stub = (BanqueService) registre.lookup(ServeurRMI.NOM_SERVICE);
            SessionAuth auth = stub.authentifier(identifiant, motDePasse);
            service = stub;
            session = auth;
        } catch (NotBoundException e) {
            throw new BanqueClientException(BanqueClientException.Type.RESEAU,
                    "Le service « " + ServeurRMI.NOM_SERVICE + " » n'est pas enregistré sur " + hote + ":" + port
                            + ". Le serveur est-il bien lancé ?", e);
        } catch (ServerException e) {
            throw traduireErreurServeur(e);
        } catch (RemoteException e) {
            throw new BanqueClientException(BanqueClientException.Type.RESEAU, messageReseau(e), e);
        }
    }

    public synchronized void deconnecter() {
        BanqueService stub = service;
        SessionAuth s = session;
        service = null;
        session = null;
        if (stub != null && s != null) {
            try {
                stub.deconnecter(s.getJeton());
            } catch (RemoteException ignore) {
                // le serveur peut déjà être arrêté ; la session locale est fermée
            }
        }
    }

    // ------------------------------------------------------------------ les 5 opérations

    public double consulterSolde(String compte) throws BanqueClientException {
        return appeler((s, jeton) -> s.consulterSolde(jeton, compte));
    }

    /** @return le nouveau solde */
    public double deposer(String compte, double montant) throws BanqueClientException {
        return appeler((s, jeton) -> s.deposer(jeton, compte, montant));
    }

    /** @return le nouveau solde */
    public double retirer(String compte, double montant) throws BanqueClientException {
        return appeler((s, jeton) -> s.retirer(jeton, compte, montant));
    }

    public boolean virer(String source, String destination, double montant) throws BanqueClientException {
        return appeler((s, jeton) -> s.virer(jeton, source, destination, montant));
    }

    public List<Transaction> listerHistorique(String compte) throws BanqueClientException {
        return appeler((s, jeton) -> s.listerHistorique(jeton, compte));
    }

    // ------------------------------------------------------------------ gestion des erreurs

    private <T> T appeler(AppelDistant<T> appel) throws BanqueClientException {
        BanqueService stub = service;
        SessionAuth s = session;
        if (stub == null || s == null) {
            throw new BanqueClientException(BanqueClientException.Type.RESEAU,
                    "Vous n'êtes pas connecté au serveur.", null);
        }
        try {
            return appel.executer(stub, s.getJeton());
        } catch (RemoteException e) {
            throw traduire(e);
        }
    }

    /**
     * Le serveur signale ses erreurs métier (ou de contrôle d'accès) par une RemoteException ;
     * RMI la transporte jusqu'au client enveloppée dans une ServerException. Toute autre
     * RemoteException (ConnectException, SSLException, NoSuchObjectException...) est une panne réseau.
     */
    private BanqueClientException traduire(RemoteException e) {
        if (e instanceof ServerException se) {
            return traduireErreurServeur(se);
        }
        service = null; // le stub n'est plus fiable : l'interface repassera en "déconnecté"
        session = null;
        return new BanqueClientException(BanqueClientException.Type.RESEAU, messageReseau(e), e);
    }

    private static BanqueClientException traduireErreurServeur(ServerException e) {
        Throwable cause = e.getCause();
        String message = (cause != null && cause.getMessage() != null) ? cause.getMessage() : e.getMessage();
        return new BanqueClientException(BanqueClientException.Type.METIER, message, e);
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
        if (racine instanceof SSLException) {
            return "Échec de la négociation TLS avec le serveur : certificat invalide ou connexion non chiffrée.";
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
