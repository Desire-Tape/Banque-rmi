package com.banque.security;

import com.banque.model.SessionAuth;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.rmi.RemoteException;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Gère l'authentification des utilisateurs, la signature des jetons de session (HMAC-SHA256)
 * et le contrôle d'accès par compte sur le serveur RMI.
 */
public class GestionnaireAuth {

    private static final long DUREE_SESSION_MS = 2 * 60 * 60 * 1000L; // 2 heures
    private static final Base64.Encoder BASE64_URL = Base64.getUrlEncoder().withoutPadding();

    private static final class Profil {
        final String identifiant;
        final String nomComplet;
        final String role;
        final List<String> comptesAutorises;
        final byte[] sel;
        final byte[] empreinteMotDePasse;

        Profil(String identifiant, String nomComplet, String role, List<String> comptesAutorises,
               byte[] sel, byte[] empreinteMotDePasse) {
            this.identifiant = identifiant;
            this.nomComplet = nomComplet;
            this.role = role;
            this.comptesAutorises = List.copyOf(comptesAutorises);
            this.sel = sel;
            this.empreinteMotDePasse = empreinteMotDePasse;
        }
    }

    private final Map<String, Profil> profils = new ConcurrentHashMap<>();
    private final Set<String> jetonsActifs = ConcurrentHashMap.newKeySet();
    private final SecureRandom alea = new SecureRandom();
    private final byte[] cleHmac = new byte[32];

    public GestionnaireAuth() {
        alea.nextBytes(cleHmac);
        enregistrer("conseiller", "banque2026", "Conseiller Agence", "CONSEILLER",
                List.of("CPT-001", "CPT-002", "CPT-003"));
        enregistrer("jean", "jean123", "Kouassi Jean", "CLIENT", List.of("CPT-001"));
        enregistrer("aminata", "aminata123", "Touré Aminata", "CLIENT", List.of("CPT-002"));
        enregistrer("ibrahim", "ibrahim123", "Koné Ibrahim", "CLIENT", List.of("CPT-003"));
    }

    private void enregistrer(String identifiant, String motDePasse, String nomComplet, String role,
                             List<String> comptesAutorises) {
        byte[] sel = new byte[16];
        alea.nextBytes(sel);
        byte[] empreinte = hacherMotDePasse(sel, motDePasse);
        profils.put(identifiant.toLowerCase(),
                new Profil(identifiant.toLowerCase(), nomComplet, role, comptesAutorises, sel, empreinte));
    }

    /** Vérifie les identifiants et émet un jeton de session signé. */
    public SessionAuth authentifier(String identifiant, String motDePasse) throws RemoteException {
        if (identifiant == null || identifiant.isBlank() || motDePasse == null || motDePasse.isEmpty()) {
            throw new RemoteException("Identifiant ou mot de passe incorrect.");
        }
        Profil profil = profils.get(identifiant.trim().toLowerCase());
        if (profil == null) {
            throw new RemoteException("Identifiant ou mot de passe incorrect.");
        }
        byte[] candidat = hacherMotDePasse(profil.sel, motDePasse);
        if (!MessageDigest.isEqual(profil.empreinteMotDePasse, candidat)) {
            throw new RemoteException("Identifiant ou mot de passe incorrect.");
        }

        long expiration = System.currentTimeMillis() + DUREE_SESSION_MS;
        byte[] nonce = new byte[12];
        alea.nextBytes(nonce);
        String corps = profil.identifiant + "|" + profil.role + "|" + expiration + "|"
                + BASE64_URL.encodeToString(nonce);
        String jeton = corps + "." + signerHmac(corps);
        jetonsActifs.add(jeton);

        return new SessionAuth(jeton, profil.identifiant, profil.nomComplet, profil.role, profil.comptesAutorises);
    }

    /** Révoque un jeton lors de la déconnexion du client. */
    public void revoquer(String jeton) {
        if (jeton != null && !jeton.isBlank()) {
            jetonsActifs.remove(jeton);
        }
    }

    /**
     * Valide le jeton de session (présence, révocation, expiration et signature HMAC) puis
     * vérifie que l'utilisateur connecté est autorisé sur {@code numeroCompte}.
     */
    public void verifierAccesCompte(String jeton, String numeroCompte) throws RemoteException {
        Profil profil = validerJeton(jeton);
        if (numeroCompte == null || numeroCompte.isBlank()) {
            return; // la validation métier du numéro de compte lèvera l'erreur habituelle
        }
        String normalise = numeroCompte.trim().toUpperCase();
        if ("CONSEILLER".equals(profil.role)) {
            return;
        }
        if (!profil.comptesAutorises.contains(normalise)) {
            throw new RemoteException("Accès refusé : le compte " + normalise
                    + " n'appartient pas à l'utilisateur « " + profil.identifiant + " ».");
        }
    }

    private Profil validerJeton(String jeton) throws RemoteException {
        if (jeton == null || jeton.isBlank() || !jetonsActifs.contains(jeton)) {
            throw new RemoteException("Session invalide ou expirée. Veuillez vous reconnecter.");
        }
        int sep = jeton.lastIndexOf('.');
        if (sep <= 0 || sep == jeton.length() - 1) {
            jetonsActifs.remove(jeton);
            throw new RemoteException("Session invalide ou expirée. Veuillez vous reconnecter.");
        }
        String corps = jeton.substring(0, sep);
        String signatureRecue = jeton.substring(sep + 1);
        String signatureAttendue = signerHmac(corps);
        if (!MessageDigest.isEqual(signatureRecue.getBytes(StandardCharsets.UTF_8),
                signatureAttendue.getBytes(StandardCharsets.UTF_8))) {
            jetonsActifs.remove(jeton);
            throw new RemoteException("Session invalide ou expirée. Veuillez vous reconnecter.");
        }

        String[] champs = corps.split("\\|");
        if (champs.length != 4) {
            jetonsActifs.remove(jeton);
            throw new RemoteException("Session invalide ou expirée. Veuillez vous reconnecter.");
        }
        long expiration;
        try {
            expiration = Long.parseLong(champs[2]);
        } catch (NumberFormatException e) {
            jetonsActifs.remove(jeton);
            throw new RemoteException("Session invalide ou expirée. Veuillez vous reconnecter.");
        }
        if (System.currentTimeMillis() > expiration) {
            jetonsActifs.remove(jeton);
            throw new RemoteException("Session invalide ou expirée. Veuillez vous reconnecter.");
        }
        Profil profil = profils.get(champs[0]);
        if (profil == null) {
            jetonsActifs.remove(jeton);
            throw new RemoteException("Session invalide ou expirée. Veuillez vous reconnecter.");
        }
        return profil;
    }

    private static byte[] hacherMotDePasse(byte[] sel, String motDePasse) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            md.update(sel);
            md.update((byte) ':');
            return md.digest(motDePasse.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("Algorithme SHA-256 indisponible", e);
        }
    }

    private String signerHmac(String message) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(cleHmac, "HmacSHA256"));
            return BASE64_URL.encodeToString(mac.doFinal(message.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Impossible de signer le jeton HMAC-SHA256", e);
        }
    }
}
