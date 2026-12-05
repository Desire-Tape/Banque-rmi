package com.banque.rmi;

import com.banque.model.SessionAuth;
import com.banque.model.Transaction;

import java.rmi.Remote;
import java.rmi.RemoteException;
import java.util.List;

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