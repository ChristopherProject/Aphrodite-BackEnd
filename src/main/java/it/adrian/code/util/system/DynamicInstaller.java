package it.adrian.code.util.system;

import java.io.*;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

public class DynamicInstaller {

    private static final String MONGO_VERSION = "7.0.14";
    private static final String MONGO_WIN_INSTALLER = "mongodb-windows-x86_64-" + MONGO_VERSION + "-signed.msi";
    private static final String MONGO_WIN_DOWNLOAD = "https://fastdl.mongodb.org/windows/" + MONGO_WIN_INSTALLER;

    public static void install() {
        System.out.println("MongoDB not found. Starting installation...");
        switch (OSUtil.getPlatform()) {
            case linux:
                installLinux();
                break;
            case windows:
                installWindows();
                break;
            case macos:
                installMacos();
                break;
            default:
                System.err.println("Unsupported OS. Please install MongoDB manually: https://www.mongodb.com/try/download/community");
        }
    }

    public static boolean checkMongoDB() {
        switch (OSUtil.getPlatform()) {
            case linux:
            case macos:
                return runCommandSilently("mongod", "--version");
            case windows:
                // Check common installation paths across multiple versions
                for (int major = 6; major <= 8; major++) {
                    for (int minor = 0; minor <= 3; minor++) {
                        File dir = new File("C:\\Program Files\\MongoDB\\Server\\" + major + "." + minor + "\\bin\\mongod.exe");
                        if (dir.exists()) return true;
                    }
                }
                return runCommandSilently("mongod", "--version");
            default:
                return false;
        }
    }

    private static void installLinux() {
        String distro = detectLinuxDistro();
        System.out.println("Detected Linux distro family: " + distro);
        try {
            if (distro.equals("debian")) {
                runShell("sudo apt-get install -y gnupg curl");
                runShell("curl -fsSL https://www.mongodb.org/static/pgp/server-7.0.asc | sudo gpg -o /usr/share/keyrings/mongodb-server-7.0.gpg --dearmor");
                runShell("echo \"deb [ signed-by=/usr/share/keyrings/mongodb-server-7.0.gpg ] https://repo.mongodb.org/apt/ubuntu jammy/mongodb-org/7.0 multiverse\" | sudo tee /etc/apt/sources.list.d/mongodb-org-7.0.list");
                runShell("sudo apt-get update && sudo apt-get install -y mongodb-org");
            } else if (distro.equals("rhel")) {
                runShell("sudo tee /etc/yum.repos.d/mongodb-org-7.0.repo <<'EOF'\n[mongodb-org-7.0]\nname=MongoDB Repository\nbaseurl=https://repo.mongodb.org/yum/redhat/8/mongodb-org/7.0/x86_64/\ngpgcheck=1\nenabled=1\ngpgkey=https://www.mongodb.org/static/pgp/server-7.0.asc\nEOF");
                runShell("sudo yum install -y mongodb-org");
            } else {
                System.err.println("Unknown distro. Attempting generic apt install...");
                runShell("sudo apt-get update && sudo apt-get install -y mongodb");
            }
            startService("mongod");
        } catch (Exception e) {
            System.err.println("Linux installation failed: " + e.getMessage());
        }
    }

    private static void installWindows() {
        System.out.println("Downloading MongoDB " + MONGO_VERSION + " for Windows...");
        String tempDir = System.getenv("TEMP");
        Path savedPath = Path.of(tempDir, MONGO_WIN_INSTALLER);
        downloadFile(MONGO_WIN_DOWNLOAD, savedPath);
        System.out.println("Running installer (this may require UAC elevation)...");
        try {
            ProcessBuilder pb = new ProcessBuilder(
                    "msiexec", "/i", savedPath.toString(),
                    "/quiet", "/qn",
                    "ADDLOCAL=ServerNoService",
                    "/log", Path.of(tempDir, "mongodb_install.log").toString()
            );
            pb.redirectErrorStream(true);
            Process process = pb.start();
            printOutput(process);
            int exitCode = process.waitFor();
            if (exitCode == 0) {
                System.out.println("MongoDB installation completed successfully.");
                System.out.println("Starting MongoDB service...");
                new ProcessBuilder("net", "start", "MongoDB").start().waitFor();
            } else {
                System.err.println("MongoDB installation failed. Exit code: " + exitCode);
                System.err.println("Check log: " + tempDir + "\\mongodb_install.log");
            }
        } catch (IOException | InterruptedException e) {
            System.err.println("Windows installation error: " + e.getMessage());
        }
    }

    private static void installMacos() {
        System.out.println("Installing MongoDB via Homebrew...");
        try {
            if (!runCommandSilently("brew", "--version")) {
                System.err.println("Homebrew not found. Please install Homebrew first: https://brew.sh");
                return;
            }
            runShell("brew tap mongodb/brew && brew update && brew install mongodb-community@7.0");
            startService("mongodb-community");
            System.out.println("MongoDB installation completed successfully.");
        } catch (Exception e) {
            System.err.println("macOS installation error: " + e.getMessage());
        }
    }

    private static void startService(String serviceName) {
        System.out.println("Starting " + serviceName + " service...");
        try {
            boolean usedSystemctl = runCommandSilently("systemctl", "start", serviceName);
            if (!usedSystemctl) {
                runCommandSilently("service", serviceName, "start");
            }
        } catch (Exception e) {
            System.err.println("Could not start service: " + e.getMessage());
        }
    }

    private static String detectLinuxDistro() {
        try {
            File osRelease = new File("/etc/os-release");
            if (osRelease.exists()) {
                try (BufferedReader reader = new BufferedReader(new FileReader(osRelease))) {
                    String line;
                    while ((line = reader.readLine()) != null) {
                        if (line.startsWith("ID_LIKE=") || line.startsWith("ID=")) {
                            String val = line.split("=")[1].replace("\"", "").toLowerCase();
                            if (val.contains("debian") || val.contains("ubuntu")) return "debian";
                            if (val.contains("rhel") || val.contains("centos") || val.contains("fedora")) return "rhel";
                        }
                    }
                }
            }
        } catch (IOException e) {
            System.err.println("Could not detect Linux distro: " + e.getMessage());
        }
        return "debian";
    }

    private static boolean runCommandSilently(String... command) {
        try {
            ProcessBuilder pb = new ProcessBuilder(command);
            pb.redirectErrorStream(true);
            Process p = pb.start();
            p.getInputStream().transferTo(OutputStream.nullOutputStream());
            return p.waitFor() == 0;
        } catch (Exception e) {
            return false;
        }
    }

    private static void runShell(String command) throws IOException, InterruptedException {
        ProcessBuilder pb = new ProcessBuilder("bash", "-c", command);
        pb.redirectErrorStream(true);
        Process process = pb.start();
        printOutput(process);
        int code = process.waitFor();
        if (code != 0) System.err.println("Command exited with code " + code + ": " + command);
    }

    private static void printOutput(Process process) throws IOException {
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
            String line;
            while ((line = reader.readLine()) != null) {
                System.out.println("[MongoDB installer] " + line);
            }
        }
    }

    private static void downloadFile(String url, Path destination) {
        try (InputStream in = new URL(url).openStream()) {
            System.out.println("Downloading from: " + url);
            Files.copy(in, destination, StandardCopyOption.REPLACE_EXISTING);
            System.out.println("Download complete: " + destination);
        } catch (IOException e) {
            System.err.println("Download failed: " + e.getMessage());
        }
    }
}
