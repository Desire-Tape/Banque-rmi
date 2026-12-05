package com.banque.model;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;

/**
 * Représente une session authentifiée retournée par le serveur RMI après vérification des identifiants.
 */
public class SessionAuth implements Serializable {
    private static final long serialVersionUID = 1L;

    private final String jeton;
    private final String identifiant;
    private final String nomComplet;
    private final String role;
    private final List<String> comptesAutorises;

    public SessionAuth(String jeton, String identifiant, String nomComplet, String role,
                       List<String> comptesAutorises) {
        this.jeton = jeton;
        this.identifiant = identifiant;
        this.nomComplet = nomComplet;
        this.role = role;
        this.comptesAutorises = new ArrayList<>(comptesAutorises);
    }

    public String getJeton() {
        return jeton;
    }

    public String getIdentifiant() {
        return identifiant;
    }

    public String getNomComplet() {
        return nomComplet;
    }

    public String getRole() {
        return role;
    }

    public List<String> getComptesAutorises() {
        return new ArrayList<>(comptesAutorises);
    }

    /** Indique si cette session autorise l'accès au compte demandé. */
    public boolean peutAcceder(String numeroCompte) {
        if ("CONSEILLER".equals(role)) {
            return true;
        }
        if (numeroCompte == null) {
            return false;
        }
        return comptesAutorises.contains(numeroCompte.trim().toUpperCase());
    }
}
