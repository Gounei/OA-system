package com.example.flowoa.config;

import com.example.flowoa.domain.MeetingRoom;
import com.example.flowoa.repository.MeetingRoomRepository;
import org.springframework.boot.CommandLineRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@Profile("(demo | test) & !mysql & !prod")
public class MeetingRoomInitializer implements CommandLineRunner {
    private final MeetingRoomRepository rooms;
    private final Environment env;

    public MeetingRoomInitializer(MeetingRoomRepository rooms, Environment env) {
        this.rooms = rooms;
        this.env = env;
    }

    @Override
    @Transactional
    public void run(String... args) {
        if (!env.getRequiredProperty("spring.datasource.url").startsWith("jdbc:h2:") || rooms.count() > 0) return;
        create("3F · 第一会议室", 6);
        create("3F · 第二会议室", 10);
        create("5F · 培训室", 30);
    }

    private void create(String name, int capacity) {
        var room = new MeetingRoom();
        room.setName(name);
        room.setCapacity(capacity);
        room.setEnabled(true);
        rooms.save(room);
    }
}
