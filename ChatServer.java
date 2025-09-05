

## How to Run

1. *Save files* below as ChatServer.java and ChatClient.java in the same folder.
2. *Compile*:

   bash
   javac ChatServer.java ChatClient.java
   
3. *Start server* (default port 5000):

   bash
   java ChatServer 5000
   

   (Port is optional; defaults to 5000 if omitted.)
4. *Start clients* (in separate terminals):

   bash
   java ChatClient localhost 5000
   

   You’ll be prompted for a nickname. Start multiple clients to chat in real time.

---

## File: ChatServer.java

java
/*
 * ChatServer.java
 * A multithreaded chat server using Java sockets.
 * Each client is handled by a dedicated ClientHandler thread.
 *
 * Commands supported from clients:
 *   /nick <newName>   -> Change nickname (must be unique)
 *   /w <user> <msg>   -> Whisper (private message) to <user>
 *   /users            -> List currently connected users
 *   /quit             -> Disconnect cleanly
 * Otherwise, lines are broadcast to everyone.
 */

import java.io.*;
import java.net.*;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.*;

public class ChatServer {
    private final int port;

    // Map nick -> handler (thread-safe)
    private final ConcurrentMap<String, ClientHandler> clients = new ConcurrentHashMap<>();

    // For generating default unique names
    private final AtomicInteger anonCounter = new AtomicInteger(1);

    public ChatServer(int port) {
        this.port = port;
    }

    public void start() throws IOException {
        try (ServerSocket serverSocket = new ServerSocket(port)) {
            log("Server started on port " + port + ". Waiting for clients...");
            while (true) {
                Socket socket = serverSocket.accept();
                socket.setTcpNoDelay(true);
                ClientHandler handler = new ClientHandler(socket);
                new Thread(handler, "ClientHandler-" + socket.getPort()).start();
            }
        }
    }

    private void log(String msg) {
        String ts = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"));
        System.out.println("[" + ts + "] " + msg);
    }

    private void broadcast(String from, String message) {
        String formatted = "[" + from + "] " + message;
        for (ClientHandler ch : clients.values()) {
            ch.send(formatted);
        }
        log("Broadcast from " + from + ": " + message);
    }

    private boolean sendPrivate(String from, String to, String message) {
        ClientHandler target = clients.get(to);
        if (target == null) return false;
        String formatted = "[PM " + from + " → " + to + "] " + message;
        target.send(formatted);
        // Echo to sender as confirmation
        ClientHandler sender = clients.get(from);
        if (sender != null && sender != target) sender.send(formatted);
        log("Private from " + from + " to " + to + ": " + message);
        return true;
    }

    private List<String> listUsers() {
        List<String> names = new ArrayList<>(clients.keySet());
        Collections.sort(names, String.CASE_INSENSITIVE_ORDER);
        return names;
    }

    private class ClientHandler implements Runnable {
        private final Socket socket;
        private BufferedReader in;
        private PrintWriter out;
        private String nick;

        ClientHandler(Socket socket) {
            this.socket = socket;
        }

        @Override
        public void run() {
            try {
                in = new BufferedReader(new InputStreamReader(socket.getInputStream()));
                out = new PrintWriter(new OutputStreamWriter(socket.getOutputStream()), true);

                // Assign a default unique nickname
                nick = "User" + String.format("%03d", anonCounter.getAndIncrement());
                while (clients.putIfAbsent(nick, this) != null) {
                    nick = "User" + String.format("%03d", anonCounter.getAndIncrement());
                }

                send("Welcome to the chat! Your temporary nick is '" + nick + "'. Type /nick <name> to change it.");
                broadcast("SERVER", nick + " joined the chat.");
                log(nick + " connected from " + socket.getRemoteSocketAddress());

                String line;
                while ((line = in.readLine()) != null) {
                    line = line.trim();
                    if (line.isEmpty()) continue;

                    if (line.startsWith("/")) {
                        handleCommand(line);
                    } else {
                        broadcast(nick, line);
                    }
                }
            } catch (IOException e) {
                log("I/O error with " + nick + ": " + e.getMessage());
            } finally {
                disconnect();
            }
        }

        private void handleCommand(String cmdLine) {
            try {
                if (cmdLine.equalsIgnoreCase("/quit")) {
                    send("Goodbye!");
                    disconnect();
                    return;
                }

                if (cmdLine.equalsIgnoreCase("/users")) {
                    send("Online: " + String.join(", ", listUsers()));
                    return;
                }

                if (cmdLine.toLowerCase().startsWith("/nick ")) {
                    String[] parts = cmdLine.split("\\s+", 2);
                    if (parts.length < 2 || parts[1].isBlank()) {
                        send("Usage: /nick <newName>");
                        return;
                    }
                    String newNick = parts[1].trim();
                    if (!newNick.matches("[A-Za-z0-9_]{3,20}")) {
                        send("Nick must be 3–20 chars: letters, digits, underscore.");
                        return;
                    }
                    if (clients.containsKey(newNick)) {
                        send("That nick is already taken.");
                        return;
                    }
                    clients.remove(nick);
                    clients.put(newNick, this);
                    String old = nick;
                    nick = newNick;
                    broadcast("SERVER", old + " is now known as " + nick + ".");
                    return;
                }

                if (cmdLine.toLowerCase().startsWith("/w ")) {
                    String[] parts = cmdLine.split("\\s+", 3);
                    if (parts.length < 3) {
                        send("Usage: /w <user> <message>");
                        return;
                    }
                    String to = parts[1];
                    String msg = parts[2];
                    if (!sendPrivate(nick, to, msg)) {
                        send("User '" + to + "' not found.");
                    }
                    return;
                }

                send("Unknown command. Available: /nick, /w, /users, /quit");
            } catch (Exception e) {
                send("Command error: " + e.getMessage());
            }
        }

        void send(String msg) {
            if (out != null) out.println(msg);
        }

        void disconnect() {
            try {
                if (nick != null && clients.remove(nick) != null) {
                    broadcast("SERVER", nick + " left the chat.");
                    log(nick + " disconnected.");
                }
                if (in != null) in.close();
                if (out != null) out.close();
                if (socket != null && !socket.isClosed()) socket.close();
            } catch (IOException ignored) { }
        }
    }

    public static void main(String[] args) {
        int port = 5000;
        if (args.length >= 1) {
            try { port = Integer.parseInt(args[0]); } catch (NumberFormatException ignored) {}
        }
        try {
            new ChatServer(port).start();
        } catch (IOException e) {
            System.err.println("Failed to start server: " + e.getMessage());
        }
    }
}


---

## File: ChatClient.java

```java
/*
 * ChatClient.java
 * Console chat client that connects to ChatServer.
 * Spawns a reader thread to print server messages while the main thread
 * reads user input and sends it to the server in real time.
 */

import java.io.*;
import java.net.*;
import java.util.Scanner;

public class ChatClient {
    private final String host;
    private final int port;

    public ChatClient(String host, int port) {
        this.host = host;
        this.port = port;
    }

    public void start() {
        try (Socket socket = new Socket(host, port);
             BufferedReader in = new BufferedReader(new InputStreamReader(socket.getInputStream()));
             PrintWriter out = new PrintWriter(new OutputStreamWriter(socket.getOutputStream()), true);
             Scanner scanner = new Scanner(System.in)) {

            System.out.println("Connected to server " + host + ":" + port);

            // Thread to read from server and print to console
            Thread reader = new Thread(() -> {
                try {
                    String line;
                    while ((line = in.readLine()) != null) {
                        System.out.println(line);
                    }
                } catch (IOException e) {
                    System.out.println("Disconnected from server.");
                }
            }, "ServerReader");
            reader.setDaemon(true);
            reader.start();

            // Optionally set nickname at start
            System.out.print("Enter your nickname (or press Enter for default): ");
            String nick = scanner.nextLine().trim();
            if (!nick.isEmpty()) {
                out.println("/nick " + nick);
            }

            System.out.println("Type messages and press Enter to send.");
            System.out.println("Commands: /nick <name>, /w <user> <msg>, /users, /quit");

            while (true) {
                if (!scanner.hasNextLine()) break;
                String line = scanner.nextLine();
                out.println(line);
                if ("/quit".equalsIgnoreCase(line.trim())) {
                    break; // allow clean exit
                }
            }

            System.out.println("Bye!");
        } catch (IOException e) {
            System.err.println("Unable to connect: " + e.getMessage());
        }
    }

    public static void main(String[] args) {
        String host = (args.length >= 1) ? args[0] : "localhost";
        int port = 5000;
        if (args.length >= 2) {
            try { port = Integer.parseInt(args[1]); } catch (NumberFormatException ignored) {}
        }
        new ChatClient(host, port).start();
    }
}
