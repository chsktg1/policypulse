package policypulse;

public final class Main {
    public static void main(String[] args) throws Exception {
        int port = args.length > 0 ? Integer.parseInt(args[0])
                : Integer.parseInt(System.getenv().getOrDefault("PORT", "8080"));
        PolicyPulseServer server = new PolicyPulseServer(new InMemoryPolicyStore());
        server.start(port);
        System.out.println("PolicyPulse listening on port " + server.port());
    }
}
