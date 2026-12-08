/*
 * Copyright 2017-2021 the original author or authors.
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

package com.google.cloud.spring.autoconfigure.pubsub.health;

import com.google.api.gax.core.CredentialsProvider;
import com.google.api.gax.core.ExecutorProvider;
import com.google.api.gax.core.FixedExecutorProvider;
import com.google.cloud.monitoring.v3.MetricServiceClient;
import com.google.cloud.monitoring.v3.MetricServiceSettings;
import com.google.cloud.spring.autoconfigure.pubsub.GcpPubSubAutoConfiguration;
import com.google.cloud.spring.autoconfigure.pubsub.GcpPubSubProperties;
import com.google.cloud.spring.core.Credentials;
import com.google.cloud.spring.core.CredentialsSupplier;
import com.google.cloud.spring.core.DefaultCredentialsProvider;
import com.google.cloud.spring.core.GcpProjectIdProvider;
import com.google.cloud.spring.core.GcpScope;
import com.google.cloud.spring.pubsub.core.health.HealthTrackerRegistry;
import com.google.cloud.spring.pubsub.core.health.HealthTrackerRegistryImpl;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigureBefore;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.health.autoconfigure.contributor.CompositeHealthContributorConfiguration;
import org.springframework.boot.health.autoconfigure.contributor.ConditionalOnEnabledHealthIndicator;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.context.annotation.Bean;
import org.springframework.lang.Nullable;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

/**
 * @since 2.0.6
 */
@AutoConfiguration
@ConditionalOnClass({HealthIndicator.class, MetricServiceClient.class})
@ConditionalOnEnabledHealthIndicator("pubsub-subscriber")
@ConditionalOnProperty({
  "spring.cloud.gcp.pubsub.health.lagThreshold",
  "spring.cloud.gcp.pubsub.health.backlogThreshold"
})
@AutoConfigureBefore(GcpPubSubAutoConfiguration.class)
@EnableConfigurationProperties(GcpPubSubProperties.class)
public class PubSubSubscriptionHealthIndicatorAutoConfiguration
    extends CompositeHealthContributorConfiguration<
        PubSubSubscriptionHealthIndicator, HealthTrackerRegistry> {

  private static final String MONITORING_READ_SCOPE =
      "https://www.googleapis.com/auth/monitoring.read";

  private static final String MONITORING_SCOPE = "https://www.googleapis.com/auth/monitoring";

  private static final String DEFAULT_SCOPES_PLACEHOLDER = "DEFAULT_SCOPES";

  private final GcpPubSubProperties gcpPubSubProperties;

  private final String projectId;

  @Nullable private final CredentialsProvider credentialsProvider;

  public PubSubSubscriptionHealthIndicatorAutoConfiguration(
      GcpPubSubProperties gcpPubSubProperties, GcpProjectIdProvider projectIdProvider) {
    this(gcpPubSubProperties, projectIdProvider, null);
  }

  @Autowired
  public PubSubSubscriptionHealthIndicatorAutoConfiguration(
      GcpPubSubProperties gcpPubSubProperties,
      GcpProjectIdProvider projectIdProvider,
      @Nullable ObjectProvider<CredentialsProvider> credentialsProvider) {
    super(PubSubSubscriptionHealthIndicator::new);
    this.projectId =
        (gcpPubSubProperties.getProjectId() != null)
            ? gcpPubSubProperties.getProjectId()
            : projectIdProvider.getProjectId();
    this.gcpPubSubProperties = gcpPubSubProperties;
    this.credentialsProvider =
        credentialsProvider != null ? credentialsProvider.getIfAvailable() : null;
  }

  @Bean
  @ConditionalOnMissingBean
  public MetricServiceClient metricServiceClient() throws IOException {
    MetricServiceSettings.Builder settingsBuilder = MetricServiceSettings.newBuilder();
    // Propagate configured credentials and universe domain so lag/backlog health checks do not
    // fall back to default ADC or googleapis.com.
    CredentialsProvider resolvedCredentialsProvider =
        this.gcpPubSubProperties.getCredentials().hasKey()
            ? new DefaultCredentialsProvider(
                monitoringCredentialsSupplier(this.gcpPubSubProperties))
            : this.credentialsProvider;
    if (resolvedCredentialsProvider != null) {
      settingsBuilder.setCredentialsProvider(resolvedCredentialsProvider);
    }
    String universeDomain = this.gcpPubSubProperties.resolveUniverseDomain();
    if (universeDomain != null) {
      settingsBuilder.setUniverseDomain(universeDomain);
    }
    return MetricServiceClient.create(settingsBuilder.build());
  }

  /**
   * Builds a non-mutating {@link CredentialsSupplier} copy with Cloud Monitoring read scope
   * included so {@link MetricServiceClient} can query time series when per-module Pub/Sub
   * credentials default to the Pub/Sub-only scope.
   */
  static CredentialsSupplier monitoringCredentialsSupplier(GcpPubSubProperties properties) {
    Credentials source = properties.getCredentials();
    List<String> scopes = new ArrayList<>();
    if (source.getScopes() != null) {
      scopes.addAll(source.getScopes());
    }
    boolean hasMonitoringReadScope =
        scopes.contains(MONITORING_READ_SCOPE)
            || scopes.contains(MONITORING_SCOPE)
            || scopes.contains(GcpScope.CLOUD_PLATFORM.getUrl())
            || scopes.contains(DEFAULT_SCOPES_PLACEHOLDER);
    // Append monitoring.read when no compatible monitoring/cloud-platform scope is configured.
    if (!hasMonitoringReadScope) {
      scopes.add(MONITORING_READ_SCOPE);
    }
    Credentials copy = new Credentials();
    copy.setLocation(source.getLocation());
    copy.setEncodedKey(source.getEncodedKey());
    copy.setScopes(scopes);
    return () -> copy;
  }

  @Bean
  @ConditionalOnMissingBean(name = "pubSubHealthThreadPool")
  public ThreadPoolTaskScheduler pubSubHealthThreadPool() {
    ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
    scheduler.setPoolSize(gcpPubSubProperties.getHealth().getExecutorThreads());
    scheduler.setThreadNamePrefix("gcp-pubsub-health");
    scheduler.setDaemon(true);
    return scheduler;
  }

  @Bean
  @ConditionalOnMissingBean(name = "healthCheckExecutorProvider")
  public ExecutorProvider healthCheckExecutorProvider(
      @Qualifier("pubSubHealthThreadPool") ThreadPoolTaskScheduler scheduler) {
    return FixedExecutorProvider.create(scheduler.getScheduledExecutor());
  }

  @Bean
  @ConditionalOnMissingBean(name = "healthTrackerRegistry")
  public HealthTrackerRegistry healthTrackerRegistry(
      MetricServiceClient metricServiceClient,
      @Qualifier("healthCheckExecutorProvider") ExecutorProvider executorProvider) {
    return new HealthTrackerRegistryImpl(
        projectId,
        metricServiceClient,
        gcpPubSubProperties.getHealth().getLagThreshold(),
        gcpPubSubProperties.getHealth().getBacklogThreshold(),
        gcpPubSubProperties.getHealth().getLookUpInterval(),
        executorProvider);
  }

  @Bean
  @ConditionalOnMissingBean(name = "pubSubSubscriptionHealthIndicator")
  public PubSubSubscriptionHealthIndicator pubSubSubscriptionHealthIndicator(
      HealthTrackerRegistry healthTrackerRegistry) {
    return new PubSubSubscriptionHealthIndicator(healthTrackerRegistry);
  }
}
