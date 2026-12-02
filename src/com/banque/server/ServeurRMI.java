package com.banque.server;

import com.banque.rmi.BanqueService;
import java.rmi.registry.LocateRegistry;
import java.rmi.registry.Registry;

public class ServeurRMI {
    public static final int PORT = 1099;
    public static final String NOM_SERVICE = "BanqueService";

    public static void main(String[] args) {
        try {
            // 1. Démarrage du registre RMI sur le port 1099
            Registry registry = LocateRegistry.createRegistry(PORT);

            // 2. Instanciation et exportation de l'objet distant
            BanqueService service = new BanqueServiceImpl();

            // 3. Publication dans l'annuaire sous le nom "BanqueService"
            registry.rebind(NOM_SERVICE, service);

            System.out.println("=========================================");
            System.out.println(" Serveur RMI Banque démarré avec succès !");
            System.out.println(" Port : " + PORT + " | Service : " + NOM_SERVICE);
            System.out.println(" Comptes initiaux : CPT-001, CPT-002, CPT-003");
            System.out.println("=========================================");
        } catch (Exception e) {
            System.err.println("Erreur lors du démarrage du serveur RMI : " + e.getMessage());
            e.printStackTrace();
        }
    }
}
