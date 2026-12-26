package com.example.flowoa;

import java.util.TimeZone;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.cache.annotation.EnableCaching;

import com.example.flowportal.PortalApplication;

@SpringBootApplication
@EnableCaching
public class FlowOaApplication {

    public static void main(String[] args) {
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Shanghai"));
        if (args.length == 1 && "--flowoa-portal".equals(args[0])) {
            PortalApplication.run();
            return;
        }
        SpringApplication.run(FlowOaApplication.class, args);
    }
}
