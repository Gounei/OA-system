package com.example.flowoa.mail;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.ClassPathResource;

/** 只有本次 OA 独占启动的 Compose 实例随 OA 停止。数据卷独立保留。 */
final class LocalMailServer implements AutoCloseable {
    private static final Logger log = LoggerFactory.getLogger(LocalMailServer.class);
    private final Path directory;
    private final MailDocker docker;
    private FileChannel channel;
    private FileLock lock;
    private boolean owned;

    LocalMailServer(Path directory, MailDocker docker) {
        this.directory = directory;
        this.docker = docker;
    }

    void start() throws IOException, InterruptedException {
        Files.createDirectories(directory);
        if (directory.getFileSystem().supportedFileAttributeViews().contains("posix")) {
            Files.setPosixFilePermissions(directory, PosixFilePermissions.fromString("rwx------"));
        }
        channel = FileChannel.open(directory.resolve("service.lock"), StandardOpenOption.CREATE, StandardOpenOption.WRITE);
        lock = channel.tryLock();
        if (lock == null) throw new IOException("另一 OA 实例正在管理本地邮件服务");
        docker.ensureLocalEngine();
        try (var resource = new ClassPathResource("mail/compose.yaml").getInputStream()) {
            Files.copy(resource, directory.resolve("compose.yaml"), StandardCopyOption.REPLACE_EXISTING);
        }
        if (alreadyRunning()) return;
        for (int port : new int[]{18443, 10465, 10993}) {
            try (var socket = new ServerSocket()) {
                socket.bind(new InetSocketAddress("127.0.0.1", port));
            } catch (IOException busy) {
                throw new IOException("本机邮件端口 " + port + " 已占用，未接管其他进程");
            }
        }
        owned = true;
        docker.compose("up", "-d", "mail");
        new StalwartSetup(docker, directory).prepare();
        docker.compose("up", "-d", "--no-deps", "gateway");
    }

    private boolean alreadyRunning() throws IOException, InterruptedException {
        String rows = docker.compose("ps", "-a", "--format",
                "{{.Service}}|{{.State}}|{{.Label \"com.docker.compose.project.working_dir\"}}");
        int active = 0;
        for (String line : rows.lines().toList()) {
            String[] parts = line.split("[|]", 3);
            if (parts.length != 3 || !Set.of("mail", "gateway").contains(parts[0])
                    || !sameDirectory(parts[2])) throw new IOException("Docker 中已有其他同名项目，已跳过");
            if ("running".equals(parts[1])) active++;
            else if (!Set.of("created", "exited").contains(parts[1])) throw new IOException("已有邮件容器状态异常");
        }
        if (active == 1) throw new IOException("邮件容器仅部分运行，请先检查本机 flowoa-mail 项目");
        return active == 2;
    }

    private boolean sameDirectory(String label) throws IOException {
        Path source = Path.of(label);
        return source.isAbsolute() && Files.isDirectory(source) && Files.isSameFile(source, directory);
    }

    @Override
    public void close() throws IOException {
        boolean interrupted = Thread.interrupted();
        try {
            if (owned) docker.compose("stop", "-t", "8", "gateway", "mail");
        } catch (InterruptedException stopped) {
            interrupted = true;
        } catch (IOException failure) {
            log.warn("本地邮件服务未正常停止，请检查 flowoa-mail 容器");
        } finally {
            if (interrupted) Thread.currentThread().interrupt();
            if (lock != null) lock.close();
            if (channel != null) channel.close();
        }
    }
}
