package com.banque.rmi;

import com.banque.model.Transaction;
import java.rmi.Remote;
import java.rmi.RemoteException;
import java.util.List;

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