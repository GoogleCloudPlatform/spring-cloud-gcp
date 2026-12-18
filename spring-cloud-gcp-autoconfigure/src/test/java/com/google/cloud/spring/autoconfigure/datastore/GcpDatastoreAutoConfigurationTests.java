/*
 * Copyright 2017-2019 the original author or authors.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.google.cloud.spring.autoconfigure.datastore;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import com.google.api.gax.core.CredentialsProvider;
import com.google.api.gax.core.NoCredentialsProvider;
import com.google.cloud.NoCredentials;
import com.google.cloud.ServiceOptions;
import com.google.cloud.datastore.Datastore;
import com.google.cloud.datastore.DatastoreOptions;
import com.google.cloud.http.HttpTransportOptions;
import com.google.cloud.spring.autoconfigure.core.GcpContextAutoConfiguration;
import com.google.cloud.spring.autoconfigure.datastore.health.DatastoreHealthIndicator;
import com.google.cloud.spring.autoconfigure.datastore.health.DatastoreHealthIndicatorAutoConfiguration;
import com.google.cloud.spring.core.GcpProjectIdProvider;
import com.google.cloud.spring.data.datastore.core.DatastoreOperations;
import com.google.cloud.spring.data.datastore.core.DatastoreTemplate;
import com.google.cloud.spring.data.datastore.core.DatastoreTransactionManager;
import com.google.cloud.spring.data.datastore.core.mapping.DatastoreMappingContext;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.NoSuchBeanDefinitionException;
import org.springframework.boot.autoconfigure.AutoConfigurationPackage;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.ResolvableType;
import org.springframework.data.rest.webmvc.spi.BackendIdConverter;

/** Tests for Datastore auto-config. */
class GcpDatastoreAutoConfigurationTests {

  /** Mock datastore for use in configuration. */
  public static Datastore MOCK_CLIENT = mock(Datastore.class);

  private ApplicationContextRunner contextRunner =
      new ApplicationContextRunner()
          .withConfiguration(
              AutoConfigurations.of(
                  GcpDatastoreAutoConfiguration.class,
                  GcpContextAutoConfiguration.class,
                  DatastoreTransactionManagerAutoConfiguration.class,
                  DatastoreRepositoriesAutoConfiguration.class,
                  DatastoreHealthIndicatorAutoConfiguration.class))
          .withUserConfiguration(TestConfiguration.class)
          .withPropertyValues(
              "spring.cloud.gcp.datastore.project-id=test-project",
              "spring.cloud.gcp.datastore.database-id=test-database",
              "spring.cloud.gcp.datastore.namespace=testNamespace",
              "spring.cloud.gcp.datastore.host=localhost:8081",
              "management.health.datastore.enabled=false");

  @Test
  void testUserDatastoreBean() {
    ApplicationContextRunner runner =
        new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(GcpDatastoreAutoConfiguration.class))
            .withUserConfiguration(TestConfigurationWithDatastoreBean.class)
            .withPropertyValues(
                "spring.cloud.gcp.datastore.project-id=test-project",
                "spring.cloud.gcp.datastore.database-id=test-database",
                "spring.cloud.gcp.datastore.namespace=testNamespace",
                "spring.cloud.gcp.datastore.host=localhost:8081",
                "management.health.datastore.enabled=false");

    runner.run(
        context -> {
          assertThat(getDatastoreBean(context)).isSameAs(MOCK_CLIENT);
        });
  }

  @Test
  void testUserDatastoreBeanNamespace() {
    ApplicationContextRunner runner =
        new ApplicationContextRunner()
            .withConfiguration(
                AutoConfigurations.of(
                    GcpDatastoreAutoConfiguration.class, GcpContextAutoConfiguration.class))
            .withUserConfiguration(TestConfigurationWithDatastoreBeanNamespaceProvider.class)
            .withPropertyValues(
                "spring.cloud.gcp.datastore.project-id=test-project",
                "spring.cloud.gcp.datastore.database-id=test-database",
                "spring.cloud.gcp.datastore.namespace=testNamespace",
                "spring.cloud.gcp.datastore.host=localhost:8081",
                "management.health.datastore.enabled=false");

    assertThatThrownBy(() -> runner.run(context -> getDatastoreBean(context)))
        .isInstanceOf(RuntimeException.class)
        .hasMessageContaining("failed to start");
  }

  @Test
  void testDatastoreSimpleClient() {
    this.contextRunner.run(context -> assertThat(context.getBean(Datastore.class)).isNotNull());
  }

  @Test
  void testDatastoreOptionsCorrectlySet() {
    this.contextRunner.run(
        context -> {
          DatastoreOptions datastoreOptions = getDatastoreBean(context).getOptions();
          assertThat(datastoreOptions.getRetrySettings())
              .isEqualTo(ServiceOptions.getDefaultRetrySettings());
          assertThat(datastoreOptions.getProjectId()).isEqualTo("test-project");
          assertThat(datastoreOptions.getDatabaseId()).isEqualTo("test-database");
          assertThat(datastoreOptions.getNamespace()).isEqualTo("testNamespace");
          assertThat(datastoreOptions.getHost()).isEqualTo("localhost:8081");
        });
  }

  @Test
  void httpTimeoutsAndPartialRetryOverrides() {
    this.contextRunner
        .withPropertyValues(
            "spring.cloud.gcp.datastore.use-http-json=true",
            "spring.cloud.gcp.datastore.timeout.connect-timeout-ms=1234",
            "spring.cloud.gcp.datastore.timeout.read-timeout-ms=5678",
            "spring.cloud.gcp.datastore.retry.max-attempts=1")
        .run(
            context -> {
              DatastoreOptions options = getDatastoreBean(context).getOptions();
              HttpTransportOptions http = (HttpTransportOptions) options.getTransportOptions();
              assertThat(http.getConnectTimeout()).isEqualTo(1234);
              assertThat(http.getReadTimeout()).isEqualTo(5678);
              assertThat(options.getRetrySettings())
                  .isEqualTo(
                      ServiceOptions.getDefaultRetrySettings().toBuilder().setMaxAttempts(1).build());
            });
  }

  @Test
  void grpcUsesRetrySettingsWithoutSwitchingToHttp() {
    this.contextRunner
        .withPropertyValues(
            "spring.cloud.gcp.datastore.timeout.read-timeout-ms=1234",
            "spring.cloud.gcp.datastore.retry.total-timeout=12s",
            "spring.cloud.gcp.datastore.retry.initial-rpc-timeout=1s",
            "spring.cloud.gcp.datastore.retry.max-rpc-timeout=4s",
            "spring.cloud.gcp.datastore.retry.rpc-timeout-multiplier=1.5",
            "spring.cloud.gcp.datastore.retry.initial-retry-delay=100ms",
            "spring.cloud.gcp.datastore.retry.max-retry-delay=2s",
            "spring.cloud.gcp.datastore.retry.retry-delay-multiplier=1.2")
        .run(
            context -> {
              DatastoreOptions options = getDatastoreBean(context).getOptions();
              assertThat(options.getTransportOptions()).isNotInstanceOf(HttpTransportOptions.class);
              assertThat(options.getRetrySettings())
                  .isEqualTo(
                      ServiceOptions.getDefaultRetrySettings().toBuilder()
                          .setTotalTimeoutDuration(Duration.ofSeconds(12))
                          .setInitialRpcTimeoutDuration(Duration.ofSeconds(1))
                          .setMaxRpcTimeoutDuration(Duration.ofSeconds(4))
                          .setRpcTimeoutMultiplier(1.5)
                          .setInitialRetryDelayDuration(Duration.ofMillis(100))
                          .setMaxRetryDelayDuration(Duration.ofSeconds(2))
                          .setRetryDelayMultiplier(1.2)
                          .build());
            });
  }

  @Test
  void testDatastoreHttpJsonTransportOption() {
    this.contextRunner
        .withPropertyValues("spring.cloud.gcp.datastore.use-http-json=true")
        .run(
            context -> {
              DatastoreOptions datastoreOptions = getDatastoreBean(context).getOptions();
              assertThat(datastoreOptions.getTransportOptions())
                  .isInstanceOf(HttpTransportOptions.class);
            });
  }

  @Test
  void testDatastoreDefaultTransportOption() {
    this.contextRunner.run(
        context -> {
          DatastoreOptions datastoreOptions = getDatastoreBean(context).getOptions();
          assertThat(datastoreOptions.getTransportOptions())
              .isNotInstanceOf(HttpTransportOptions.class);
        });
  }

  @Test
  void testDatastoreHttpJsonTransportOptionWithExplicitFalse() {
    this.contextRunner
        .withPropertyValues("spring.cloud.gcp.datastore.use-http-json=false")
        .run(
            context -> {
              DatastoreOptions datastoreOptions = getDatastoreBean(context).getOptions();
              assertThat(datastoreOptions.getTransportOptions())
                  .isNotInstanceOf(HttpTransportOptions.class);
            });
  }

  @Test
  void testDatastoreHttpJsonTransportWithNamespaceProvider() {
    ApplicationContextRunner runner =
        new ApplicationContextRunner()
            .withConfiguration(
                AutoConfigurations.of(
                    GcpDatastoreAutoConfiguration.class, GcpContextAutoConfiguration.class))
            .withUserConfiguration(TestConfigurationWithNamespaceProviderOnly.class)
            .withPropertyValues(
                "spring.cloud.gcp.datastore.project-id=test-project",
                "spring.cloud.gcp.datastore.host=localhost:8081",
                "spring.cloud.gcp.datastore.use-http-json=true",
                "spring.cloud.gcp.datastore.timeout.read-timeout-ms=3456",
                "management.health.datastore.enabled=false");

    runner.run(
        context -> {
          DatastoreProvider provider = context.getBean(DatastoreProvider.class);
          assertThat(provider).isNotNull();
          Datastore client = provider.get();
          assertThat(client.getOptions().getTransportOptions())
              .isInstanceOf(HttpTransportOptions.class);
          HttpTransportOptions http =
              (HttpTransportOptions) client.getOptions().getTransportOptions();
          assertThat(http.getReadTimeout()).isEqualTo(3456);
          assertThat(http.getConnectTimeout())
              .isEqualTo(HttpTransportOptions.newBuilder().build().getConnectTimeout());
          assertThat(client.getOptions().getNamespace()).isEqualTo("dynamic-namespace");
        });
  }

  @Test
  void testDatastoreTemplateWithHttpJsonTransport() {
    this.contextRunner
        .withPropertyValues("spring.cloud.gcp.datastore.use-http-json=true")
        .run(
            context -> {
              assertThat(context.getBean(DatastoreTemplate.class)).isNotNull();
            });
  }

  @Test
  void testDatastoreEmulatorCredentialsConfig() {
    this.contextRunner.run(
        context -> {
          CredentialsProvider defaultCredentialsProvider =
              context.getBean(CredentialsProvider.class);
          assertThat(defaultCredentialsProvider).isNotInstanceOf(NoCredentialsProvider.class);

          DatastoreOptions datastoreOptions = getDatastoreBean(context).getOptions();
          assertThat(datastoreOptions.getCredentials()).isInstanceOf(NoCredentials.class);
        });
  }

  @Test
  void testDatastoreOperationsCreated() {
    this.contextRunner.run(
        context -> assertThat(context.getBean(DatastoreOperations.class)).isNotNull());
  }

  @Test
  void testTestRepositoryCreated() {
    this.contextRunner.run(
        context -> assertThat(context.getBean(TestRepository.class)).isNotNull());
  }

  @Test
  void testIdConverterCreated() {
    this.contextRunner.run(
        context -> {
          BackendIdConverter idConverter = context.getBean(BackendIdConverter.class);
          assertThat(idConverter).isNotNull();
          assertThat(idConverter).isInstanceOf(DatastoreKeyIdConverter.class);
        });
  }

  @Test
  void datastoreTransactionManagerCreated() {
    this.contextRunner.run(
        context -> {
          DatastoreTransactionManager transactionManager =
              context.getBean(DatastoreTransactionManager.class);
          assertThat(transactionManager).isNotNull();
          assertThat(transactionManager).isInstanceOf(DatastoreTransactionManager.class);
        });
  }

  @Test
  void testDatastoreHealthIndicatorNotCreated() {
    this.contextRunner.run(
        context ->
            assertThatExceptionOfType(NoSuchBeanDefinitionException.class)
                .isThrownBy(() -> context.getBean(DatastoreHealthIndicator.class)));
  }

  @Test
  void testSkipNullValueDefaultToFalse() {
    this.contextRunner.run(
        context -> {
          DatastoreMappingContext datastoreMappingContext =
              context.getBean(DatastoreMappingContext.class);
          assertThat(datastoreMappingContext).isNotNull();
          assertThat(datastoreMappingContext.isSkipNullValue()).isFalse();
        });
  }

  @Test
  void testSkipNullValueSetToTrue() {
    this.contextRunner
        .withPropertyValues("spring.cloud.gcp.datastore.skip-null-value=true")
        .run(
            context -> {
              DatastoreMappingContext datastoreMappingContext =
                  context.getBean(DatastoreMappingContext.class);
              assertThat(datastoreMappingContext).isNotNull();
              assertThat(datastoreMappingContext.isSkipNullValue()).isTrue();
            });
  }

  @Test
  void testCachedDatastoreProviderBoundedEvictionAndClose() throws Exception {
    Datastore client1 = mock(Datastore.class);
    Datastore client2 = mock(Datastore.class);
    Datastore client3 = mock(Datastore.class);

    AtomicReference<String> namespace = new AtomicReference<>("ns1");
    GcpDatastoreAutoConfiguration.CachedDatastoreProvider provider =
        new GcpDatastoreAutoConfiguration.CachedDatastoreProvider(
            namespace::get,
            2,
            ns -> {
              switch (ns) {
                case "ns1":
                  return client1;
                case "ns2":
                  return client2;
                case "ns3":
                  return client3;
                default:
                  return mock(Datastore.class);
              }
            });

    assertThat(provider.get()).isSameAs(client1);
    namespace.set("ns2");
    assertThat(provider.get()).isSameAs(client2);
    assertThat(provider.size()).isEqualTo(2);

    // Accessing ns3 should evict the eldest (ns1) and close it
    namespace.set("ns3");
    assertThat(provider.get()).isSameAs(client3);
    assertThat(provider.size()).isEqualTo(2);

    verify(client1).close();
    verify(client2, never()).close();
    verify(client3, never()).close();

    // Closing provider should close all remaining clients (ns2, ns3)
    provider.close();
    verify(client2).close();
    verify(client3).close();
    assertThat(provider.size()).isEqualTo(0);
    assertThatThrownBy(() -> provider.get())
        .isInstanceOf(IllegalStateException.class)
        .hasMessage("DatastoreProvider has been closed");
  }

  // Verifies configuration of the cache-capacity property.
  @Test
  void testDatastoreCacheCapacityProperty() {
    this.contextRunner
        .withPropertyValues("spring.cloud.gcp.datastore.cache-capacity=50")
        .run(
            context -> {
              GcpDatastoreProperties properties = context.getBean(GcpDatastoreProperties.class);
              assertThat(properties.getCacheCapacity()).isEqualTo(50);
            });
  }

  // Verifies that DatastoreProvider is registered as an AutoCloseable bean in the context
  // and closes cleanly on context shutdown.
  @Test
  void testDatastoreProviderClosedOnContextShutdown() {
    ApplicationContextRunner runner =
        new ApplicationContextRunner()
            .withConfiguration(
                AutoConfigurations.of(
                    GcpDatastoreAutoConfiguration.class, GcpContextAutoConfiguration.class))
            .withUserConfiguration(TestConfigurationWithNamespaceProviderOnly.class)
            .withPropertyValues(
                "spring.cloud.gcp.datastore.project-id=test-project",
                "spring.cloud.gcp.datastore.host=localhost:8081",
                "management.health.datastore.enabled=false");

    AtomicReference<DatastoreProvider> providerRef = new AtomicReference<>();
    runner.run(
        context -> {
          DatastoreProvider provider = context.getBean(DatastoreProvider.class);
          assertThat(provider).isNotNull();
          providerRef.set(provider);
          Datastore client = provider.get();
          assertThat(client).isNotNull();
        });

    assertThatThrownBy(() -> providerRef.get().get())
        .isInstanceOf(IllegalStateException.class)
        .hasMessage("DatastoreProvider has been closed");
  }

  private Datastore getDatastoreBean(ApplicationContext context) {
    return (Datastore)
        ((Supplier)
                context.getBean(
                    context
                        .getBeanNamesForType(
                            ResolvableType.forClassWithGenerics(Supplier.class, Datastore.class))[
                        0]))
            .get();
  }

  /** Spring Boot config for tests. */
  @AutoConfigurationPackage
  static class TestConfiguration {

    @Bean
    public CredentialsProvider credentialsProvider() {
      return () -> NoCredentials.getInstance();
    }
  }

  /** Spring Boot config for tests with custom Datastore Bean. */
  @Configuration
  static class TestConfigurationWithDatastoreBean {

    @Bean
    public CredentialsProvider credentialsProvider() {
      return () -> NoCredentials.getInstance();
    }

    @Bean
    public GcpProjectIdProvider gcpProjectIdProvider() {
      return () -> "project123";
    }

    @Bean
    public Datastore datastore() {
      return MOCK_CLIENT;
    }
  }

  /** Spring Boot config for tests with custom Datastore Bean. */
  @Configuration
  static class TestConfigurationWithDatastoreBeanNamespaceProvider {

    @Bean
    public CredentialsProvider credentialsProvider() {
      return () -> NoCredentials.getInstance();
    }

    @Bean
    public Datastore datastore() {
      return MOCK_CLIENT;
    }

    @Bean
    public DatastoreNamespaceProvider datastoreNamespaceProvider() {
      return () -> "blah";
    }
  }

  /** Spring Boot config for tests with only DatastoreNamespaceProvider. */
  @Configuration
  static class TestConfigurationWithNamespaceProviderOnly {

    @Bean
    public CredentialsProvider credentialsProvider() {
      return () -> NoCredentials.getInstance();
    }

    @Bean
    public DatastoreNamespaceProvider datastoreNamespaceProvider() {
      return () -> "dynamic-namespace";
    }
  }
}
