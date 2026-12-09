import service.*;
import ui.HttpApiServer;

/** Entry point: loads data, wires services, starts the server on localhost:8080. */
public class Main {
    public static void main(String[] args) throws Exception {
        // ADAPT: constructors below are assumed; match your T03/T04 classes.
        FileManager fileManager = new FileManager("data");        // loads users/merit/subjects .txt
        UserManager userManager = new UserManager(fileManager);
        MeritService meritService = new MeritService(fileManager, userManager);
        AIService aiService = new AIService();                    // reads GEMINI_API_KEY itself

        new HttpApiServer(userManager, meritService, aiService).start();
    }
}
