package com.banque.server;

import com.banque.model.Compte;
import com.banque.model.SessionAuth;
import com.banque.model.Transaction;
import com.banque.rmi.BanqueService;
import com.banque.security.GestionnaireAuth;
import java.rmi.RemoteException;
import java.rmi.server.RMIClientSocketFactory;
import java.rmi.server.RMIServerSocketFactory;
import java.rmi.server.UnicastRemoteObject;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

public class BanqueServiceImpl extends UnicastRemoteObject implements BanqueService {
    private static final long serialVersionUID = 1L;

    private final Map<String, Compte> comptes = new ConcurrentHashMap<>();
    private final AtomicInteger compteurTx = new AtomicInteger(1);
    private final GestionnaireAuth auth = new GestionnaireAuth();

    public BanqueServiceImpl(int portService, RMIClientSocketFactory csf, RMIServerSocketFactory ssf)
            throws RemoteException {
        super(portService, csf, ssf);
        // Jeu de données standardisé partagé avec le binôme gRPC
        comptes.put("CPT-001", new Compte("CPT-001", "Kouassi Jean", 500000.0));
        comptes.put("CPT-002", new Compte("CPT-002", "Touré Aminata", 250000.0));
        comptes.put("CPT-003", new Compte("CPT-003", "Koné Ibrahim", 100000.0));
    }

    @Override
    public SessionAuth authentifier(String identifiant, String motDePasse) throws RemoteException {
        return auth.authentifier(identifiant, motDePasse);
    }

    @Override
    public void deconnecter(String jeton) throws RemoteException {
        auth.revoquer(jeton);
    }

    private Compte getCompteExistant(String numeroCompte) throws RemoteException {
        if (numeroCompte == null || numeroCompte.isBlank()) {
            throw new RemoteException("Numéro de compte invalide.");
        }
        Compte c = comptes.get(numeroCompte.trim().toUpperCase());
        if (c == null) {
            throw new RemoteException("Compte introuvable : " + numeroCompte);
        }
        return c;
    }

    private void verifierMontantPositif(double montant) throws RemoteException {
        if (montant <= 0) {
            throw new RemoteException("Le montant doit être strictement positif.");
        }
    }

    private String genererIdTransaction() {
        return String.format("TX-%04d", compteurTx.getAndIncrement());
    }

    @Override
    public double consulterSolde(String jeton, String numeroCompte) throws RemoteException {
        auth.verifierAccesCompte(jeton, numeroCompte);
        Compte c = getCompteExistant(numeroCompte);
        synchronized (c) {
            return c.getSolde();
        }
    }

    @Override
    public double deposer(String jeton, String numeroCompte, double montant) throws RemoteException {
        auth.verifierAccesCompte(jeton, numeroCompte);
        verifierMontantPositif(montant);
        Compte c = getCompteExistant(numeroCompte);
        synchronized (c) {
            double nouveauSolde = c.getSolde() + montant;
            c.setSolde(nouveauSolde);
            c.ajouterTransaction(new Transaction(
                    genererIdTransaction(), "DEPOT", montant, "Dépôt sur le compte " + c.getNumeroCompte()
            ));
            return nouveauSolde;
        }
    }

    @Override
    public double retirer(String jeton, String numeroCompte, double montant) throws RemoteException {
        auth.verifierAccesCompte(jeton, numeroCompte);
        verifierMontantPositif(montant);
        Compte c = getCompteExistant(numeroCompte);
        synchronized (c) {
            if (c.getSolde() < montant) {
                throw new RemoteException("Solde insuffisant sur le compte " + c.getNumeroCompte()
                        + " (Disponible : " + c.getSolde() + " FCFA)");
            }
            double nouveauSolde = c.getSolde() - montant;
            c.setSolde(nouveauSolde);
            c.ajouterTransaction(new Transaction(
                    genererIdTransaction(), "RETRAIT", montant, "Retrait sur le compte " + c.getNumeroCompte()
            ));
            return nouveauSolde;
        }
    }

    @Override
    public boolean virer(String jeton, String compteSource, String compteDestination, double montant)
            throws RemoteException {
        auth.verifierAccesCompte(jeton, compteSource);
        verifierMontantPositif(montant);
        Compte src = getCompteExistant(compteSource);
        Compte dst = getCompteExistant(compteDestination);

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

                String txId = genererIdTransaction();
                src.ajouterTransaction(new Transaction(
                        txId + "-E", "VIREMENT_EMIS", montant, "Virement vers " + dst.getNumeroCompte()
                ));
                dst.ajouterTransaction(new Transaction(
                        txId + "-R", "VIREMENT_RECU", montant, "Virement reçu de " + src.getNumeroCompte()
                ));
                return true;
            }
        }
    }

    @Override
    public List<Transaction> listerHistorique(String jeton, String numeroCompte) throws RemoteException {
        auth.verifierAccesCompte(jeton, numeroCompte);
        Compte c = getCompteExistant(numeroCompte);
        synchronized (c) {
            return c.getHistorique();
        }
    }
}