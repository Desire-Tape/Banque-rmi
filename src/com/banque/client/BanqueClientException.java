package com.banque.client;

/**
 * Erreur remontée par le client RMI, déjà "traduite" pour l'interface utilisateur.
 *
 * Deux familles d'erreurs à ne pas confondre :
 *  - METIER : le serveur a répondu mais a refusé l'opération (solde insuffisant, compte introuvable...).
 *  - RESEAU : le serveur est injoignable, arrêté, redémarré ou ne répond plus.
 */
public class BanqueClientException extends Exception {
    private static final long serialVersionUID = 1L;

    public enum Type { METIER, RESEAU }

    private final Type type;

    public BanqueClientException(Type type, String message, Throwable cause) {
        super(message, cause);
        this.type = type;
    }

    public Type getType() { return type; }

    public boolean estErreurReseau() { return type == Type.RESEAU; }
}
