package com.scrooge.crm.usermanagement.infrastructure.maintenance;
import com.scrooge.crm.usermanagement.domain.bootstrap.RootBootstrapService;
import org.slf4j.Logger; import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnNotWebApplication;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
/** Explicit non-web ECS maintenance command. */
@Component @ConditionalOnNotWebApplication @ConditionalOnProperty(name="crm.maintenance.command", havingValue="bootstrap-root")
public class RootBootstrapCommand implements ApplicationRunner {
 private static final Logger log=LoggerFactory.getLogger(RootBootstrapCommand.class); private final RootBootstrapService roots;
 public RootBootstrapCommand(RootBootstrapService roots){this.roots=roots;}
 @Override public void run(org.springframework.boot.ApplicationArguments args){ if(!args.getNonOptionArgs().isEmpty()||!args.getOptionNames().isEmpty()) throw new IllegalArgumentException("bootstrap-root accepts no arguments"); log.info("Root bootstrap completed for users {}",roots.bootstrap()); }
}
