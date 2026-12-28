/*
 * Copyright 2017-2018 the original author or authors.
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

package com.google.cloud.spring.stream.binder.pubsub.provisioning;

import com.google.api.gax.rpc.AlreadyExistsException;
import com.google.api.gax.rpc.ApiException;
import com.google.api.gax.rpc.StatusCode;
import com.google.cloud.spring.pubsub.PubSubAdmin;
import com.google.cloud.spring.pubsub.support.PubSubSubscriptionUtils;
import com.google.cloud.spring.pubsub.support.PubSubTopicUtils;
import com.google.cloud.spring.stream.binder.pubsub.properties.PubSubConsumerProperties;
import com.google.cloud.spring.stream.binder.pubsub.properties.PubSubProducerProperties;
import com.google.pubsub.v1.DeadLetterPolicy;
import com.google.pubsub.v1.ExpirationPolicy;
import com.google.pubsub.v1.ProjectSubscriptionName;
import com.google.pubsub.v1.Subscription;
import com.google.pubsub.v1.Topic;
import com.google.pubsub.v1.TopicName;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.springframework.cloud.stream.binder.ExtendedConsumerProperties;
import org.springframework.cloud.stream.binder.ExtendedProducerProperties;
import org.springframework.cloud.stream.provisioning.ConsumerDestination;
import org.springframework.cloud.stream.provisioning.ProducerDestination;
import org.springframework.cloud.stream.provisioning.ProvisioningException;
import org.springframework.cloud.stream.provisioning.ProvisioningProvider;
import org.springframework.util.Assert;
import org.springframework.util.StringUtils;

/** Provisioning provider for Pub/Sub. */
public class PubSubChannelProvisioner
    implements ProvisioningProvider<
        ExtendedConsumerProperties<PubSubConsumerProperties>,
        ExtendedProducerProperties<PubSubProducerProperties>> {

  private static final Log LOGGER = LogFactory.getLog(PubSubChannelProvisioner.class);

  private final PubSubAdmin pubSubAdmin;

  private final Set<String> anonymousGroupSubscriptionNames = new HashSet<>();

  public PubSubChannelProvisioner(PubSubAdmin pubSubAdmin) {
    this.pubSubAdmin = pubSubAdmin;
  }

  @Override
  public ProducerDestination provisionProducerDestination(
      String topic, ExtendedProducerProperties<PubSubProducerProperties> properties) {
    boolean autoCreate = properties.getExtension().isAutoCreateResources();
    if (autoCreate) {
      ensureTopicExists(topic, autoCreate);
    }

    return new PubSubProducerDestination(topic);
  }

  @Override
  public ConsumerDestination provisionConsumerDestination(
      String topicName,
      String group,
      ExtendedConsumerProperties<PubSubConsumerProperties> properties) {

    String customName = properties.getExtension().getSubscriptionName();

    boolean autoCreate = properties.getExtension().isAutoCreateResources();

    // topicName may be either the short or fully-qualified version.
    String topicShortName =
        TopicName.isParsableFrom(topicName) ? TopicName.parse(topicName).getTopic() : topicName;
    if (autoCreate) {
      ensureTopicExists(topicShortName, autoCreate);
    }

    String subscriptionName = null;
    if (StringUtils.hasText(customName)) {
      if (StringUtils.hasText(group)) {
        LOGGER.warn(
            "Either subscriptionName or group can be specified, but not both. "
                + "Using subscriptionName '"
                + customName
                + "'.");
      }
      subscriptionName = customName;
    } else if (StringUtils.hasText(group)) {
      subscriptionName = topicShortName + "." + group;
    }

    if (autoCreate) {
      if (!StringUtils.hasText(subscriptionName)) {
        // Generate anonymous random group since one wasn't provided
        subscriptionName = "anonymous." + topicShortName + "." + UUID.randomUUID();
        this.anonymousGroupSubscriptionNames.add(subscriptionName);
      }
      ensureSubscriptionExists(subscriptionName, topicName, properties.getExtension());
    }

    Assert.hasText(subscriptionName, "Subscription Name cannot be null or empty");
    return new PubSubConsumerDestination(subscriptionName);
  }

  public void afterUnbindConsumer(ConsumerDestination destination) {
    if (this.anonymousGroupSubscriptionNames.remove(destination.getName())) {
      try {
        this.pubSubAdmin.deleteSubscription(destination.getName());
      } catch (Exception ex) {
        LOGGER.warn(
            "Failed to delete auto-created anonymous subscription '"
                + destination.getName()
                + "'.");
      }
    }
  }

  Topic ensureTopicExists(String topicName, boolean autoCreate) {
    Topic topic = getTopicForAutoCreate(topicName, autoCreate);
    if (topic != null) {
      return topic;
    }

    if (autoCreate) {
      try {
        return this.pubSubAdmin.createTopic(topicName);
      } catch (AlreadyExistsException alreadyExistsException) {
        // Retry lookup once when racing with another instance or when the topic already exists.
        try {
          Topic existing = this.pubSubAdmin.getTopic(topicName);
          if (existing != null) {
            return existing;
          }
        } catch (ApiException ex) {
          // If lookup returns PERMISSION_DENIED after AlreadyExistsException, the topic is
          // confirmed to exist; synthesize a Topic carrying its canonical name.
          if (isPermissionDenied(ex)) {
            return Topic.newBuilder().setName(resolveTopicName(topicName)).build();
          }
          throw ex;
        }
      }
    }
    throw new ProvisioningException("Non-existing '" + topicName + "' topic.");
  }

  Subscription ensureSubscriptionExists(
      String subscriptionName, String topicName, PubSubConsumerProperties properties) {
    Subscription subscription = getSubscriptionForAutoCreate(subscriptionName);
    if (subscription != null) {
      return subscription;
    }
    try {
      return createSubscription(subscriptionName, topicName, properties);
    } catch (AlreadyExistsException alreadyExistsException) {
      // Retry lookup once when another instance created the subscription concurrently.
      try {
        Subscription existing = this.pubSubAdmin.getSubscription(subscriptionName);
        if (existing != null) {
          return existing;
        }
      } catch (ApiException ex) {
        // If lookup returns PERMISSION_DENIED after AlreadyExistsException, the subscription is
        // confirmed to exist; synthesize a Subscription carrying its canonical name.
        if (isPermissionDenied(ex)) {
          return Subscription.newBuilder()
              .setName(resolveSubscriptionName(subscriptionName))
              .build();
        }
        throw ex;
      }
      throw new ProvisioningException("Non-existing '" + subscriptionName + "' subscription.");
    }
  }

  /**
   * Resolves a topic name to its fully qualified resource name when {@link
   * PubSubAdmin#getProjectId()} is available.
   */
  private String resolveTopicName(String topicName) {
    if (TopicName.isParsableFrom(topicName)) {
      return topicName;
    }
    String projectId = this.pubSubAdmin.getProjectId();
    return StringUtils.hasText(projectId)
        ? PubSubTopicUtils.toTopicName(topicName, projectId).toString()
        : topicName;
  }

  /**
   * Resolves a subscription name to its fully qualified resource name when {@link
   * PubSubAdmin#getProjectId()} is available.
   */
  private String resolveSubscriptionName(String subscriptionName) {
    if (ProjectSubscriptionName.isParsableFrom(subscriptionName)) {
      return subscriptionName;
    }
    String projectId = this.pubSubAdmin.getProjectId();
    return StringUtils.hasText(projectId)
        ? PubSubSubscriptionUtils.toProjectSubscriptionName(subscriptionName, projectId).toString()
        : subscriptionName;
  }

  /**
   * Looks up a topic, returning {@code null} on {@code PERMISSION_DENIED} when auto-creation is
   * enabled so callers without project-level {@code pubsub.topics.get} can proceed to create a
   * missing topic under Pub/Sub error scrubbing.
   */
  private Topic getTopicForAutoCreate(String topicName, boolean autoCreate) {
    try {
      return this.pubSubAdmin.getTopic(topicName);
    } catch (ApiException ex) {
      // Fall back to createTopic on scrubbed PERMISSION_DENIED when auto-creation is allowed.
      if (autoCreate && isPermissionDenied(ex)) {
        return null;
      }
      throw ex;
    }
  }

  /**
   * Looks up a subscription, returning {@code null} on {@code PERMISSION_DENIED} so callers without
   * project-level {@code pubsub.subscriptions.get} can proceed to create a missing subscription
   * under Pub/Sub error scrubbing.
   */
  private Subscription getSubscriptionForAutoCreate(String subscriptionName) {
    try {
      return this.pubSubAdmin.getSubscription(subscriptionName);
    } catch (ApiException ex) {
      // Fall back to createSubscription on scrubbed PERMISSION_DENIED during auto-creation.
      if (isPermissionDenied(ex)) {
        return null;
      }
      throw ex;
    }
  }

  /** Returns whether the given {@link ApiException} carries {@code PERMISSION_DENIED}. */
  private static boolean isPermissionDenied(ApiException ex) {
    return ex.getStatusCode() != null
        && ex.getStatusCode().getCode() == StatusCode.Code.PERMISSION_DENIED;
  }

  private Subscription createSubscription(
      String subscriptionName, String topicName, PubSubConsumerProperties properties) {
    Subscription.Builder builder =
        Subscription.newBuilder().setName(subscriptionName).setTopic(topicName);

    PubSubConsumerProperties.DeadLetterPolicy deadLetterPolicy = properties.getDeadLetterPolicy();
    if (deadLetterPolicy != null) {
      String dlTopicName = deadLetterPolicy.getDeadLetterTopic();
      Assert.hasText(dlTopicName, "Dead letter policy cannot have null or empty topic");

      Topic dlTopic = ensureTopicExists(dlTopicName, properties.isAutoCreateResources());

      DeadLetterPolicy.Builder dlpBuilder =
          DeadLetterPolicy.newBuilder().setDeadLetterTopic(dlTopic.getName());

      Integer maxAttempts = deadLetterPolicy.getMaxDeliveryAttempts();
      if (maxAttempts != null) {
        dlpBuilder.setMaxDeliveryAttempts(maxAttempts);
      }
      builder.setDeadLetterPolicy(dlpBuilder);
    }

    PubSubConsumerProperties.ExpirationPolicy expirationPolicy = properties.getExpirationPolicy();
    if (expirationPolicy != null) {
      ExpirationPolicy.Builder epBuilder = ExpirationPolicy.newBuilder();

      if (expirationPolicy.getTtl() != null) {
        long desiredSeconds = expirationPolicy.getTtl().getSeconds();
        epBuilder.setTtl(
            com.google.protobuf.Duration.newBuilder().setSeconds(desiredSeconds).build());
      }

      builder.setExpirationPolicy(epBuilder);
    }

    return this.pubSubAdmin.createSubscription(builder);
  }
}
