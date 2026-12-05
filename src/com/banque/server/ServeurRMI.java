package com.banque.server;

import com.banque.rmi.BanqueService;
import com.banque.security.SecuriteRMI;

import java.rmi.registry.LocateRegistry;
import java.rmi.registry.Registry;
import java.rmi.server.RMIClientSocketFactory;
import java.rmi.server.RMIServerSocketFactory;

public class ServeurRMI {
    public static final int PORT = 1099;
    public static final int PORT_SERVICE = 1100;
    public static final String NOM_SERVICE = "BanqueService";

    public static void main(String[] args) {
        try {
            // 1. Initialisation TLS, timeouts TCP et filtre de désérialisation ObjectInputFilter
            SecuriteRMI.initialiserServeur();
            RMIClientSocketFactory csf = SecuriteRMI.creerFabriqueClientTls();
            RMIServerSocketFactory ssf = SecuriteRMI.creerFabriqueServeurTls();

            // 2. Démarrage du registre RMI chiffré sur le port fixe 1099
            Registry registry = LocateRegistry.createRegistry(PORT, csf, ssf);

            // 3. Instanciation et exportation de l'objet distant sur le port fixe 1100 en TLS
            BanqueService service = new BanqueServiceImpl(PORT_SERVICE, csf, ssf);

            // 4. Publication dans l'annuaire sous le nom "BanqueService"
            registry.rebind(NOM_SERVICE, service);

            System.out.println("==========================================================");
            System.out.println(" Serveur RMI Banque sécurisé démarré avec succès !");
            System.out.println(" Registre TLS : " + PORT + " | Service TLS : " + PORT_SERVICE);
            System.out.println(" Service : " + NOM_SERVICE + " | Filtre ObjectInputFilter actif");
            System.out.println(" Comptes initiaux : CPT-001, CPT-002, CPT-003");
            System.out.println(" Profils auth : conseiller, jean, aminata, ibrahim");
            System.out.println("==========================================================");
        } catch (Exception e) {
            System.err.println("Erreur lors du démarrage du serveur RMI : " + e.getMessage());
            e.printStackTrace();
        }
    }
}
