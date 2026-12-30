package io.boardgame.server;

import io.boardgame.avalon.Avalon;
import io.boardgame.ninja.Ninja;
import io.boardgame.uno.Uno;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.scheduling.annotation.EnableScheduling;
import java.time.Clock;

@SpringBootApplication
@EnableScheduling
public class BoardgameApplication {
    public static void main(String[] args) {
        SpringApplication.run(BoardgameApplication.class, args);
    }

    @Bean Avalon avalon() { return new Avalon(); }
    @Bean Uno uno() { return new Uno(); }
    @Bean Ninja ninja() { return new Ninja(); }
    @Bean Clock clock() { return Clock.systemUTC(); }
}
