/*
 * Copyright 2018-2020 the original author or authors.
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

import com.google.api.core.ObsoleteApi;
import com.google.cloud.spring.autoconfigure.pubsub.GcpPubSubAutoConfiguration;
import com.google.cloud.spring.pubsub.core.PubSubTemplate;
import java.util.Map;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigureAfter;
import org.springframework.boot.autoconfigure.AutoConfigureBefore;
import org.springframework.boot.autoconfigure.condition.ConditionMessage;
import org.springframework.boot.autoconfigure.condition.ConditionOutcome;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.SpringBootCondition;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.health.autoconfigure.contributor.CompositeHealthContributorConfiguration;
import org.springframework.boot.health.autoconfigure.contributor.ConditionalOnEnabledHealthIndicator;
import org.springframework.boot.health.autoconfigure.contributor.HealthContributorAutoConfiguration;
import org.springframework.boot.health.contributor.HealthContributor;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.context.annotation.Conditional;
import org.springframework.core.type.AnnotatedTypeMetadata;
import org.springframework.util.Assert;
import org.springframework.util.StringUtils;

/**
 * {@link HealthContributorAutoConfiguration Auto-configuration} for {@link PubSubHealthIndicator}.
 *
 * <p>This auto-configuration is obsolete and will be deprecated and removed in a future major
 * release along with {@link PubSubHealthIndicator}. Use passive monitoring metrics or {@link
 * PubSubSubscriptionHealthIndicatorAutoConfiguration} instead.
 *
 * @since 1.2.2
 */
@ObsoleteApi(
    "Will be deprecated and removed in a future major release along with PubSubHealthIndicator."
        + " Use passive monitoring metrics or PubSubSubscriptionHealthIndicatorAutoConfiguration"
        + " instead.")
@AutoConfiguration
@ConditionalOnClass({HealthIndicator.class, PubSubTemplate.class})
@ConditionalOnBean(PubSubTemplate.class)
@ConditionalOnEnabledHealthIndicator("pubsub")
// Require an explicit subscription so Actuator health checks do not probe random nonexistent
// subscriptions.
@Conditional(PubSubHealthIndicatorAutoConfiguration.OnSubscriptionConfiguredCondition.class)
@AutoConfigureBefore(HealthContributorAutoConfiguration.class)
@AutoConfigureAfter(GcpPubSubAutoConfiguration.class)
@EnableConfigurationProperties(PubSubHealthIndicatorProperties.class)
public class PubSubHealthIndicatorAutoConfiguration
    extends CompositeHealthContributorConfiguration<PubSubHealthIndicator, PubSubTemplate> {

  public PubSubHealthIndicatorAutoConfiguration(
      PubSubHealthIndicatorProperties pubSubHealthProperties) {
    super(
        pubSubTemplate ->
            new PubSubHealthIndicator(
                pubSubTemplate,
                pubSubHealthProperties.getSubscription(),
                pubSubHealthProperties.getTimeoutMillis(),
                pubSubHealthProperties.isAcknowledgeMessages()));
  }

  @Bean
  @ConditionalOnMissingBean(name = {"pubSubHealthIndicator", "pubSubHealthContributor"})
  public HealthContributor pubSubHealthContributor(Map<String, PubSubTemplate> pubSubTemplates) {
    Assert.notNull(pubSubTemplates, "pubSubTemplates must be provided");
    return createContributor(pubSubTemplates);
  }

  /**
   * Condition matching when {@code spring.cloud.gcp.pubsub.health.subscription} is configured with
   * non-blank text.
   */
  static class OnSubscriptionConfiguredCondition extends SpringBootCondition {

    private static final String SUBSCRIPTION_PROPERTY =
        "spring.cloud.gcp.pubsub.health.subscription";

    /** Evaluates whether an explicit Pub/Sub health check subscription is configured. */
    @Override
    public ConditionOutcome getMatchOutcome(
        ConditionContext context, AnnotatedTypeMetadata metadata) {
      String subscription =
          Binder.get(context.getEnvironment())
              .bind(SUBSCRIPTION_PROPERTY, String.class)
              .orElse(null);
      // Match only when a non-blank subscription name is provided.
      if (StringUtils.hasText(subscription)) {
        return ConditionOutcome.match(
            ConditionMessage.forCondition("Pub/Sub Health Subscription")
                .foundExactly(SUBSCRIPTION_PROPERTY));
      }
      return ConditionOutcome.noMatch(
          ConditionMessage.forCondition("Pub/Sub Health Subscription")
              .didNotFind(SUBSCRIPTION_PROPERTY)
              .atAll());
    }
  }
}
