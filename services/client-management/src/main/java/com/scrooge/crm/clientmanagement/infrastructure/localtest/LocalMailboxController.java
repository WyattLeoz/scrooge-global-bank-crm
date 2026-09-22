package com.scrooge.crm.clientmanagement.infrastructure.localtest;

import java.util.List;
import java.util.Map;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Profile("local-test")
@RequestMapping("/api/v1/local-test")
public class LocalMailboxController {
    private final JdbcTemplate jdbc;

    public LocalMailboxController(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @GetMapping("/mailbox")
    public List<Map<String, Object>> mailbox() {
        return jdbc.queryForList("select id,recipient,kind,event_id,created_at from crm_local_mailbox order by id desc limit 100");
    }
}
