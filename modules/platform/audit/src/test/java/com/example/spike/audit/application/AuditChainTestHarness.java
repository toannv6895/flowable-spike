package com.example.spike.audit.application;

import java.util.function.Supplier;

import com.example.spike.audit.infrastructure.AuditChainCheckpointEntity;
import com.example.spike.audit.infrastructure.AuditChainCheckpointRepository;
import com.example.spike.audit.infrastructure.AuditChainHeadEntity;
import com.example.spike.audit.infrastructure.AuditChainHeadRepository;
import com.example.spike.audit.infrastructure.AuditChainProperties;
import com.example.spike.audit.infrastructure.AuditOutboxEntity;
import com.example.spike.audit.infrastructure.AuditOutboxRepository;
import com.example.spike.audit.infrastructure.AuditRetentionConfigEntity;
import com.example.spike.audit.infrastructure.AuditRetentionConfigRepository;
import com.example.spike.audit.infrastructure.QuickwitProperties;
import com.example.spike.audit.infrastructure.UnifiedAuditEntity;
import com.example.spike.audit.infrastructure.UnifiedAuditRepository;
import jakarta.persistence.EntityManager;
import org.hibernate.SessionFactory;
import org.hibernate.cfg.Configuration;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;

/**
 * Real-JPA harness for chain tests (H2 always, PostgreSQL when
 * PG_TEST_URL is set): Hibernate SessionFactory over the audit
 * entities, Spring Data repositories bound to one EntityManager,
 * manual resource-local transactions (the services' Spring
 * transaction annotations are inert without a proxy; record()
 * without a caller transaction writes immediately, which is the
 * path under test).
 */
final class AuditChainTestHarness implements AutoCloseable {

    final SessionFactory sessionFactory;
    final EntityManager em;
    final UnifiedAuditService audit;
    final AuditChainService chain;
    final UnifiedAuditRepository repository;

    private AuditChainTestHarness(SessionFactory sessionFactory) {
        this.sessionFactory = sessionFactory;
        this.em = sessionFactory.createEntityManager();
        JpaRepositoryFactory factory = new JpaRepositoryFactory(em);
        this.repository = factory.getRepository(
                UnifiedAuditRepository.class);
        QuickwitProperties quickwit = new QuickwitProperties();
        quickwit.setCaptureEnabled(false);
        AuditChainProperties properties = new AuditChainProperties();
        this.audit = new UnifiedAuditService(repository,
                factory.getRepository(AuditOutboxRepository.class),
                quickwit, new AuditEventDocument(), null, em,
                properties);
        this.chain = new AuditChainService(repository,
                factory.getRepository(AuditChainHeadRepository.class),
                factory.getRepository(
                        AuditChainCheckpointRepository.class),
                factory.getRepository(
                        AuditRetentionConfigRepository.class),
                properties, audit, em,
                new org.springframework.beans.factory
                        .ObjectProvider<AuditChainService>() {
                    @Override
                    public AuditChainService getObject() {
                        return chainRef[0];
                    }
                });
        chainRef[0] = this.chain;
    }

    private final AuditChainService[] chainRef =
            new AuditChainService[1];

    static AuditChainTestHarness h2(String name) {
        Configuration config = baseConfig();
        config.setProperty("hibernate.connection.driver_class",
                org.h2.Driver.class.getName());
        config.setProperty("hibernate.connection.url",
                "jdbc:h2:mem:" + name + ";DB_CLOSE_DELAY=-1");
        config.setProperty("hibernate.connection.username", "sa");
        config.setProperty("hibernate.connection.password", "");
        config.setProperty("hibernate.hbm2ddl.auto", "create-drop");
        return new AuditChainTestHarness(
                config.buildSessionFactory());
    }

    static AuditChainTestHarness postgres(String url, String user,
                                          String password,
                                          String schema) {
        Configuration config = baseConfig();
        config.setProperty("hibernate.connection.driver_class",
                "org.postgresql.Driver");
        config.setProperty("hibernate.connection.url", url);
        config.setProperty("hibernate.connection.username", user);
        config.setProperty("hibernate.connection.password", password);
        config.setProperty("hibernate.default_schema", schema);
        config.setProperty("hibernate.hbm2ddl.auto", "none");
        return new AuditChainTestHarness(
                config.buildSessionFactory());
    }

    /** Second writer on its own connection (concurrency tests). */
    UnifiedAuditService secondWriter(EntityManager otherEm) {
        JpaRepositoryFactory factory =
                new JpaRepositoryFactory(otherEm);
        QuickwitProperties quickwit = new QuickwitProperties();
        quickwit.setCaptureEnabled(false);
        return new UnifiedAuditService(
                factory.getRepository(UnifiedAuditRepository.class),
                factory.getRepository(AuditOutboxRepository.class),
                quickwit, new AuditEventDocument(), null, otherEm,
                new AuditChainProperties());
    }

    private static Configuration baseConfig() {
        Configuration config = new Configuration();
        config.addAnnotatedClass(UnifiedAuditEntity.class);
        config.addAnnotatedClass(AuditOutboxEntity.class);
        config.addAnnotatedClass(AuditChainHeadEntity.class);
        config.addAnnotatedClass(AuditChainCheckpointEntity.class);
        config.addAnnotatedClass(AuditRetentionConfigEntity.class);
        config.setProperty("hibernate.show_sql", "false");
        return config;
    }

    <T> T tx(Supplier<T> work) {
        em.getTransaction().begin();
        try {
            T result = work.get();
            em.getTransaction().commit();
            em.clear();
            return result;
        } catch (RuntimeException e) {
            if (em.getTransaction().isActive()) {
                em.getTransaction().rollback();
            }
            em.clear();
            throw e;
        }
    }

    void txRun(Runnable work) {
        tx(() -> {
            work.run();
            return null;
        });
    }

    @Override
    public void close() {
        em.close();
        sessionFactory.close();
    }
}
