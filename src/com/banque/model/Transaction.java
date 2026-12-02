package com.banque.model;

import java.io.Serializable;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

public class Transaction implements Serializable {
    private static final long serialVersionUID = 1L;

    private final String id;
    private final String type; // DEPOT, RETRAIT, VIREMENT_EMIS, VIREMENT_RECU
    private final double montant;
    private final String dateHeure;
    private final String details;

    public Transaction(String id, String type, double montant, String details) {
        this.id = id;
        this.type = type;
        this.montant = montant;
        this.dateHeure = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"));
        this.details = details;
    }

    public String getId() { return id; }
    public String getType() { return type; }
    public double getMontant() { return montant; }
    public String getDateHeure() { return dateHeure; }
    public String getDetails() { return details; }

    @Override
    public String toString() {
        return String.format("[%s] %s | %.2f FCFA | %s (%s)", dateHeure, type, montant, details, id);
    }
}