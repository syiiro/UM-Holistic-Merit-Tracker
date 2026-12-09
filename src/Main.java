import service.MeritManager;
import service.MeritService;
import service.UserManager;
import ui.HttpApiServer;

/** Entry point: loads data, wires services, starts the server on localhost:8080. */
public class Main {
    public static void main(String[] args) throws Exception {
        UserManager userManager = new UserManager();
        MeritManager meritManager = new MeritManager();
        MeritService meritService = new MeritService(userManager, meritManager);

        new HttpApiServer(userManager, meritManager, meritService).start();
    }
}
