package com.banque.model;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;

public class Compte implements Serializable {
    private static final long serialVersionUID = 1L;

    private final String numeroCompte;
    private final String titulaire;
    private double solde;
    private final List<Transaction> historique;

    public Compte(String numeroCompte, String titulaire, double soldeInitial) {
        this.numeroCompte = numeroCompte;
        this.titulaire = titulaire;
        this.solde = soldeInitial;
        this.historique = new ArrayList<>();
    }

    public String getNumeroCompte() { return numeroCompte; }
    public String getTitulaire() { return titulaire; }
    public double getSolde() { return solde; }
    public void setSolde(double solde) { this.solde = solde; }
    public List<Transaction> getHistorique() { return new ArrayList<>(historique); }

    public void ajouterTransaction(Transaction t) {
        this.historique.add(t);
    }
}