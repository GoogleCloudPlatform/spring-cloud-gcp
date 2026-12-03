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

package com.google.cloud.spring.pubsub.support;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.AssertionsForClassTypes.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.google.api.gax.batching.FlowControlSettings;
import com.google.api.gax.batching.FlowController;
import com.google.api.gax.core.CredentialsProvider;
import com.google.api.gax.core.ExecutorProvider;
import com.google.api.gax.core.NoCredentialsProvider;
import com.google.api.gax.retrying.RetrySettings;
import com.google.api.gax.rpc.ApiCallContext;
import com.google.api.gax.rpc.FixedTransportChannelProvider;
import com.google.api.gax.rpc.StatusCode.Code;
import com.google.api.gax.rpc.TransportChannel;
import com.google.cloud.NoCredentials;
import com.google.cloud.pubsub.v1.Subscriber;
import com.google.cloud.pubsub.v1.stub.SubscriberStub;
import com.google.cloud.pubsub.v1.stub.SubscriberStubSettings;
import com.google.cloud.spring.core.GcpProjectIdProvider;
import com.google.cloud.spring.pubsub.core.PubSubConfiguration;
import com.google.cloud.spring.pubsub.core.PubSubException;
import com.google.cloud.spring.pubsub.core.health.HealthTrackerRegistry;
import com.google.cloud.spring.pubsub.core.subscriber.SubscriberCustomizer;
import com.google.pubsub.v1.ProjectSubscriptionName;
import com.google.pubsub.v1.PullRequest;
import java.io.IOException;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.apache.commons.lang3.reflect.FieldUtils;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.threeten.bp.Duration;

/** Tests for the subscriber factory. */
@ExtendWith(MockitoExtension.class)
class DefaultSubscriberFactoryTests {

  @Mock private ExecutorProvider mockExecutorProvider;

  @Mock private ExecutorProvider mockGlobalExecutorProvider;

  @Mock private TransportChannel mockTransportChannel;

  @Mock private ApiCallContext mockApiCallContext;

  @Mock private CredentialsProvider credentialsProvider;

  @Mock private PubSubConfiguration mockPubSubConfiguration;

  @Mock private PubSubConfiguration.Subscriber mockSubscriber;

  @Mock private HealthTrackerRegistry healthTrackerRegistry;

  private PubSubConfiguration pubSubConfig;

  @BeforeEach
  void setUp() {
    this.pubSubConfig = new PubSubConfiguration();
    this.pubSubConfig.initialize("some-project");
  }

  @Test
  void testNewSubscriber() {
    DefaultSubscriberFactory factory =
        new DefaultSubscriberFactory(() -> "angeldust", pubSubConfig);
    factory.setCredentialsProvider(this.credentialsProvider);

    Subscriber subscriber = factory.createSubscriber("midnight cowboy", (message, consumer) -> {});

    assertThat(subscriber.getSubscriptionNameString())
        .isEqualTo("projects/angeldust/subscriptions/midnight cowboy");
  }

  @Test
  void testNewSubscriber_noMaxAckExtensionPeriodSet_usesClientDefault()
      throws NoSuchFieldException, IllegalAccessException {
    DefaultSubscriberFactory factory = new DefaultSubscriberFactory(() -> "sealion", pubSubConfig);
    String subscriptionName = "deadbeef";

    // By default, we build a subscriber with null max ack extension period
    Duration maxAckExtensionPeriodArgument = factory.getMaxAckExtensionPeriod(subscriptionName);
    assertThat(maxAckExtensionPeriodArgument).isNull();

    // Now we check that the default in google-cloud-pubsub was used
    Subscriber subscriber = factory.createSubscriber(subscriptionName, (message, consumer) -> {});
    java.time.Duration effectiveMaxAckExtensionPeriod =
        (java.time.Duration) FieldUtils.readField(subscriber, "maxAckExtensionPeriod", true);
    java.time.Duration clientDefaultMaxAckExtensionPeriod =
        (java.time.Duration)
            FieldUtils.readField(subscriber, "DEFAULT_MAX_ACK_EXTENSION_PERIOD", true);
    assertThat(effectiveMaxAckExtensionPeriod).isEqualTo(clientDefaultMaxAckExtensionPeriod);
  }

  @Test
  void testNewSubscriber_constructorWithPubSubConfiguration() {
    GcpProjectIdProvider projectIdProvider = () -> "angeldust";
    DefaultSubscriberFactory factory =
        new DefaultSubscriberFactory(projectIdProvider, this.pubSubConfig);
    factory.setCredentialsProvider(this.credentialsProvider);

    Subscriber subscriber = factory.createSubscriber("midnight cowboy", (message, consumer) -> {});

    assertThat(subscriber.getSubscriptionNameString())
        .isEqualTo("projects/angeldust/subscriptions/midnight cowboy");
  }

  @Test
  void testNewSubscriber_constructorWithPubSubConfiguration_nullPubSubConfiguration() {

    assertThatThrownBy(() -> new DefaultSubscriberFactory(() -> "angeldust", null))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("The pub/sub configuration can't be null.");
  }

  @Test
  void testNewDefaultSubscriberFactory_nullProjectProvider() {

    assertThatThrownBy(() -> new DefaultSubscriberFactory(null, pubSubConfig))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("The project ID provider can't be null.");
  }

  @Test
  void testNewDefaultSubscriberFactory_nullProject() {

    assertThatThrownBy(() -> new DefaultSubscriberFactory(() -> null, pubSubConfig))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("The project ID can't be null or empty.");
  }

  @Test
  void testCreatePullRequest_greaterThanZeroMaxMessages() {
    DefaultSubscriberFactory factory = new DefaultSubscriberFactory(() -> "project", pubSubConfig);
    factory.setCredentialsProvider(this.credentialsProvider);

    assertThatThrownBy(() -> factory.createPullRequest("test", -1, true))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("The maxMessages must be greater than 0.");
  }

  @Test
  void testCreatePullRequest_nonNullMaxMessages() {
    DefaultSubscriberFactory factory = new DefaultSubscriberFactory(() -> "project", pubSubConfig);
    factory.setCredentialsProvider(this.credentialsProvider);

    PullRequest request = factory.createPullRequest("test", null, true);
    assertThat(request.getMaxMessages()).isEqualTo(Integer.MAX_VALUE);
  }

  @Test
  void testGetExecutorProvider_userProvidedBean() {
    DefaultSubscriberFactory factory =
        new DefaultSubscriberFactory(() -> "project", mockPubSubConfiguration);
    factory.setExecutorProvider(mockExecutorProvider);
    assertThat(factory.getExecutorProvider("name")).isSameAs(mockExecutorProvider);
  }

  @Test
  void testGetExecutorProvider_presentInMap() {
    DefaultSubscriberFactory factory =
        new DefaultSubscriberFactory(() -> "project", mockPubSubConfiguration);

    ConcurrentHashMap<ProjectSubscriptionName, ExecutorProvider> executorProviderMap =
        new ConcurrentHashMap<>();
    executorProviderMap.put(
        ProjectSubscriptionName.parse("projects/project/subscriptions/subscription-name"),
        mockExecutorProvider);
    factory.setExecutorProviderMap(executorProviderMap);

    assertThat(factory.getExecutorProvider("subscription-name")).isSameAs(mockExecutorProvider);
  }

  @Test
  void testGetExecutorProvider_fullyQualifiedNameNotInMap_pickGlobal() {
    DefaultSubscriberFactory factory =
        new DefaultSubscriberFactory(() -> "project", mockPubSubConfiguration);

    ConcurrentHashMap<ProjectSubscriptionName, ExecutorProvider> executorProviderMap =
        new ConcurrentHashMap<>();
    executorProviderMap.put(
        ProjectSubscriptionName.parse("projects/project/subscriptions/subscription-name"),
        mockExecutorProvider);
    factory.setExecutorProviderMap(executorProviderMap);
    factory.setExecutorProvider(mockGlobalExecutorProvider);

    assertThat(factory.getExecutorProvider("projects/project1/subscriptions/subscription-name"))
        .isSameAs(mockGlobalExecutorProvider);
  }

  @Test
  void testGetExecutorProvider_notPresentInMap_pickGlobal() {
    DefaultSubscriberFactory factory =
        new DefaultSubscriberFactory(() -> "project", mockPubSubConfiguration);
    factory.setExecutorProvider(mockGlobalExecutorProvider);
    assertThat(factory.getExecutorProvider("subscription-name"))
        .isSameAs(mockGlobalExecutorProvider);
  }

  @Test
  void testGetRetrySettings_userProvidedBean() {
    RetrySettings expectedRetrySettings =
        RetrySettings.newBuilder()
            .setTotalTimeout(Duration.ofSeconds(10))
            .setInitialRetryDelay(Duration.ofSeconds(10))
            .setRetryDelayMultiplier(10.0)
            .setInitialRpcTimeout(Duration.ofSeconds(10))
            .setMaxRetryDelay(Duration.ofSeconds(10))
            .setMaxAttempts(10)
            .setRpcTimeoutMultiplier(10.0)
            .setMaxRpcTimeout(Duration.ofSeconds(10))
            .build();
    DefaultSubscriberFactory factory =
        new DefaultSubscriberFactory(() -> "project", mockPubSubConfiguration);
    factory.setSubscriberStubRetrySettings(expectedRetrySettings);

    RetrySettings actualRetrySettings = factory.getRetrySettings("mySubscription");

    assertThat(actualRetrySettings.getTotalTimeout()).isEqualTo(Duration.ofSeconds(10));
    assertThat(actualRetrySettings.getInitialRetryDelay()).isEqualTo(Duration.ofSeconds(10));
    assertThat(actualRetrySettings.getRetryDelayMultiplier()).isEqualTo(10.0);
    assertThat(actualRetrySettings.getInitialRpcTimeout()).isEqualTo(Duration.ofSeconds(10));
    assertThat(actualRetrySettings.getMaxRetryDelay()).isEqualTo(Duration.ofSeconds(10));
    assertThat(actualRetrySettings.getMaxAttempts()).isEqualTo(10);
    assertThat(actualRetrySettings.getRpcTimeoutMultiplier()).isEqualTo(10.0);
    assertThat(actualRetrySettings.getMaxRpcTimeout()).isEqualTo(Duration.ofSeconds(10));
  }

  @Test
  void testGetRetrySettings_presentInMap_pickSelective() {
    GcpProjectIdProvider projectIdProvider = () -> "project";
    DefaultSubscriberFactory factory =
        new DefaultSubscriberFactory(projectIdProvider, mockPubSubConfiguration);
    RetrySettings expectedRetrySettings =
        RetrySettings.newBuilder()
            .setTotalTimeout(Duration.ofSeconds(10L))
            .setInitialRetryDelay(Duration.ofSeconds(10L))
            .setRetryDelayMultiplier(10)
            .setMaxRetryDelay(Duration.ofSeconds(10L))
            .setMaxAttempts(10)
            .setInitialRpcTimeout(Duration.ofSeconds(10L))
            .setRpcTimeoutMultiplier(10)
            .setMaxRpcTimeout(Duration.ofSeconds(10))
            .build();
    ConcurrentHashMap<ProjectSubscriptionName, RetrySettings> settingsMap =
        new ConcurrentHashMap<>();
    settingsMap.put(
        ProjectSubscriptionName.parse("projects/project/subscriptions/mySubscription"),
        expectedRetrySettings);
    factory.setRetrySettingsMap(settingsMap);

    RetrySettings actualRetrySettings = factory.getRetrySettings("mySubscription");

    assertThat(actualRetrySettings.getTotalTimeout()).isEqualTo(Duration.ofSeconds(10));
    assertThat(actualRetrySettings.getInitialRetryDelay()).isEqualTo(Duration.ofSeconds(10));
    assertThat(actualRetrySettings.getRetryDelayMultiplier()).isEqualTo(10.0);
    assertThat(actualRetrySettings.getInitialRpcTimeout()).isEqualTo(Duration.ofSeconds(10));
    assertThat(actualRetrySettings.getMaxRetryDelay()).isEqualTo(Duration.ofSeconds(10));
    assertThat(actualRetrySettings.getMaxAttempts()).isEqualTo(10);
    assertThat(actualRetrySettings.getRpcTimeoutMultiplier()).isEqualTo(10.0);
    assertThat(actualRetrySettings.getMaxRpcTimeout()).isEqualTo(Duration.ofSeconds(10));
  }

  @Test
  void testGetRetrySettings_notPresentInMap_pickGlobal() {
    GcpProjectIdProvider projectIdProvider = () -> "project";
    DefaultSubscriberFactory factory =
        new DefaultSubscriberFactory(projectIdProvider, this.pubSubConfig);
    RetrySettings expectedRetrySettings =
        RetrySettings.newBuilder()
            .setTotalTimeout(Duration.ofSeconds(10L))
            .setInitialRetryDelay(Duration.ofSeconds(10L))
            .setRetryDelayMultiplier(10)
            .setMaxRetryDelay(Duration.ofSeconds(10L))
            .setMaxAttempts(10)
            .setInitialRpcTimeout(Duration.ofSeconds(10L))
            .setRpcTimeoutMultiplier(10)
            .setMaxRpcTimeout(Duration.ofSeconds(10L))
            .build();
    factory.setGlobalRetrySettings(expectedRetrySettings);

    RetrySettings actualRetrySettings = factory.getRetrySettings("mySubscription");

    assertThat(actualRetrySettings.getTotalTimeout()).isEqualTo(Duration.ofSeconds(10));
    assertThat(actualRetrySettings.getInitialRetryDelay()).isEqualTo(Duration.ofSeconds(10));
    assertThat(actualRetrySettings.getRetryDelayMultiplier()).isEqualTo(10.0);
    assertThat(actualRetrySettings.getInitialRpcTimeout()).isEqualTo(Duration.ofSeconds(10));
    assertThat(actualRetrySettings.getMaxRetryDelay()).isEqualTo(Duration.ofSeconds(10));
    assertThat(actualRetrySettings.getMaxAttempts()).isEqualTo(10);
    assertThat(actualRetrySettings.getRpcTimeoutMultiplier()).isEqualTo(10.0);
    assertThat(actualRetrySettings.getMaxRpcTimeout()).isEqualTo(Duration.ofSeconds(10));
  }

  @Test
  void testBuildGlobalSubscriberStubSettings_retry_pickUserBean() throws IOException {
    RetrySettings expectedRetrySettings =
        RetrySettings.newBuilder()
            .setTotalTimeout(Duration.ofSeconds(10L))
            .setInitialRetryDelay(Duration.ofSeconds(10L))
            .setRetryDelayMultiplier(10.0)
            .setInitialRpcTimeout(Duration.ofSeconds(10L))
            .setMaxRetryDelay(Duration.ofSeconds(10L))
            .setMaxAttempts(10)
            .setRpcTimeoutMultiplier(10.0)
            .setMaxRpcTimeout(Duration.ofSeconds(10L))
            .build();
    DefaultSubscriberFactory factory =
        new DefaultSubscriberFactory(() -> "project", this.pubSubConfig);
    factory.setSubscriberStubRetrySettings(expectedRetrySettings);

    SubscriberStubSettings subscriberStubSettings = factory.buildGlobalSubscriberStubSettings();
    RetrySettings actualRetrySettings = subscriberStubSettings.pullSettings().getRetrySettings();

    assertThat(actualRetrySettings.getTotalTimeout()).isEqualTo(Duration.ofSeconds(10));
    assertThat(actualRetrySettings.getInitialRetryDelay()).isEqualTo(Duration.ofSeconds(10));
    assertThat(actualRetrySettings.getRetryDelayMultiplier()).isEqualTo(10.0);
    assertThat(actualRetrySettings.getInitialRpcTimeout()).isEqualTo(Duration.ofSeconds(10));
    assertThat(actualRetrySettings.getMaxRetryDelay()).isEqualTo(Duration.ofSeconds(10));
    assertThat(actualRetrySettings.getMaxAttempts()).isEqualTo(10);
    assertThat(actualRetrySettings.getRpcTimeoutMultiplier()).isEqualTo(10.0);
    assertThat(actualRetrySettings.getMaxRpcTimeout()).isEqualTo(Duration.ofSeconds(10));
  }

  @Test
  void testBuildGlobalSubscriberStubSettings_retry_pickGlobalConfiguration() throws IOException {
    DefaultSubscriberFactory factory =
        new DefaultSubscriberFactory(() -> "project", mockPubSubConfiguration);
    when(mockPubSubConfiguration.getSubscriber()).thenReturn(mockSubscriber);
    RetrySettings expectedRetrySettings =
        RetrySettings.newBuilder()
            .setTotalTimeout(Duration.ofSeconds(10L))
            .setInitialRetryDelay(Duration.ofSeconds(10L))
            .setRetryDelayMultiplier(10.0)
            .setInitialRpcTimeout(Duration.ofSeconds(10L))
            .setMaxRetryDelay(Duration.ofSeconds(10L))
            .setMaxAttempts(10)
            .setRpcTimeoutMultiplier(10.0)
            .setMaxRpcTimeout(Duration.ofSeconds(10L))
            .build();
    factory.setGlobalRetrySettings(expectedRetrySettings);

    SubscriberStubSettings subscriberStubSettings = factory.buildGlobalSubscriberStubSettings();
    RetrySettings actualRetrySettings = subscriberStubSettings.pullSettings().getRetrySettings();

    assertThat(actualRetrySettings.getTotalTimeout()).isEqualTo(Duration.ofSeconds(10));
    assertThat(actualRetrySettings.getInitialRetryDelay()).isEqualTo(Duration.ofSeconds(10));
    assertThat(actualRetrySettings.getRetryDelayMultiplier()).isEqualTo(10.0);
    assertThat(actualRetrySettings.getInitialRpcTimeout()).isEqualTo(Duration.ofSeconds(10));
    assertThat(actualRetrySettings.getMaxRetryDelay()).isEqualTo(Duration.ofSeconds(10));
    assertThat(actualRetrySettings.getMaxAttempts()).isEqualTo(10);
    assertThat(actualRetrySettings.getRpcTimeoutMultiplier()).isEqualTo(10.0);
    assertThat(actualRetrySettings.getMaxRpcTimeout()).isEqualTo(Duration.ofSeconds(10));
  }

  @Test
  void testCreateSubscriber_validateSetProperties() {
    GcpProjectIdProvider projectIdProvider = () -> "project";
    DefaultSubscriberFactory factory =
        new DefaultSubscriberFactory(projectIdProvider, mockPubSubConfiguration);
    factory.setCredentialsProvider(this.credentialsProvider);
    FlowControlSettings flowControlSettings =
        FlowControlSettings.newBuilder()
            .setLimitExceededBehavior(FlowController.LimitExceededBehavior.Ignore)
            .build();
    factory.setGlobalFlowControlSettings(flowControlSettings);
    when(mockPubSubConfiguration.computeMaxAckExtensionPeriod(
            "defaultSubscription", projectIdProvider.getProjectId()))
        .thenReturn(2L);
    when(mockPubSubConfiguration.computeMinDurationPerAckExtension(
            "defaultSubscription", projectIdProvider.getProjectId()))
        .thenReturn(3L);
    when(mockPubSubConfiguration.computeMaxDurationPerAckExtension(
            "defaultSubscription", projectIdProvider.getProjectId()))
        .thenReturn(4L);
    when(mockPubSubConfiguration.computeParallelPullCount(
            "defaultSubscription", projectIdProvider.getProjectId()))
        .thenReturn(2);
    when(mockPubSubConfiguration.computePullEndpoint(
            "defaultSubscription", projectIdProvider.getProjectId()))
        .thenReturn("test.endpoint");
    when(mockPubSubConfiguration.computeSubscriberUniverseDomain(
            "defaultSubscription", projectIdProvider.getProjectId()))
        .thenReturn("example.com");

    Subscriber expectedSubscriber =
        factory.createSubscriber("defaultSubscription", (message, consumer) -> {});

    assertThat(expectedSubscriber.getFlowControlSettings().getLimitExceededBehavior())
        .isEqualTo(FlowController.LimitExceededBehavior.Ignore);
    assertThat(expectedSubscriber)
        .hasFieldOrPropertyWithValue("maxAckExtensionPeriod", java.time.Duration.ofSeconds(2L))
        .hasFieldOrPropertyWithValue("minDurationPerAckExtension", java.time.Duration.ofSeconds(3L))
        .hasFieldOrPropertyWithValue("maxDurationPerAckExtension", java.time.Duration.ofSeconds(4L))
        .hasFieldOrPropertyWithValue("numPullers", 2)
        .hasFieldOrPropertyWithValue("subStubSettings.endpoint", "test.endpoint")
        .hasFieldOrPropertyWithValue("subStubSettings.universeDomain", "example.com");
  }

  @Test
  void testCreateSubscriber_invalidMinDurationPerAckExtension_throwsException() {
    GcpProjectIdProvider projectIdProvider = () -> "project";
    DefaultSubscriberFactory factory =
        new DefaultSubscriberFactory(projectIdProvider, mockPubSubConfiguration);
    factory.setCredentialsProvider(this.credentialsProvider);
    when(mockPubSubConfiguration.computeMinDurationPerAckExtension(
            "defaultSubscription", projectIdProvider.getProjectId()))
        .thenReturn(-4L);

    assertThatThrownBy(
            () -> factory.createSubscriber("defaultSubscription", (message, consumer) -> {}))
        .isExactlyInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void testCreateSubscriber_invalidMaxDurationPerAckExtension_throwsException() {
    GcpProjectIdProvider projectIdProvider = () -> "project";
    DefaultSubscriberFactory factory =
        new DefaultSubscriberFactory(projectIdProvider, mockPubSubConfiguration);
    factory.setCredentialsProvider(this.credentialsProvider);
    when(mockPubSubConfiguration.computeMaxDurationPerAckExtension(
            "defaultSubscription", projectIdProvider.getProjectId()))
        .thenReturn(-2L);

    assertThatThrownBy(
            () -> factory.createSubscriber("defaultSubscription", (message, consumer) -> {}))
        .isExactlyInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void testCreateSubscriber_invalidDurationPerAckExtensions_throwsException() {
    GcpProjectIdProvider projectIdProvider = () -> "project";
    DefaultSubscriberFactory factory =
        new DefaultSubscriberFactory(projectIdProvider, mockPubSubConfiguration);
    factory.setCredentialsProvider(this.credentialsProvider);
    when(mockPubSubConfiguration.computeMinDurationPerAckExtension(
            "defaultSubscription", projectIdProvider.getProjectId()))
        .thenReturn(4L);
    when(mockPubSubConfiguration.computeMaxDurationPerAckExtension(
            "defaultSubscription", projectIdProvider.getProjectId()))
        .thenReturn(3L);

    assertThatThrownBy(
            () -> factory.createSubscriber("defaultSubscription", (message, consumer) -> {}))
        .isExactlyInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void testGetFlowControlSettings_userProvidedBean() {
    FlowControlSettings expectedFlowSettings =
        FlowControlSettings.newBuilder()
            .setLimitExceededBehavior(FlowController.LimitExceededBehavior.Block)
            .setMaxOutstandingElementCount(10L)
            .setMaxOutstandingRequestBytes(10L)
            .build();
    DefaultSubscriberFactory factory =
        new DefaultSubscriberFactory(() -> "project", mockPubSubConfiguration);
    factory.setFlowControlSettings(expectedFlowSettings);

    FlowControlSettings actualFlowSettings = factory.getFlowControlSettings("defaultSubscription1");

    assertThat(actualFlowSettings.getLimitExceededBehavior())
        .isEqualTo(FlowController.LimitExceededBehavior.Block);
    assertThat(actualFlowSettings.getMaxOutstandingElementCount()).isEqualTo(10L);
    assertThat(actualFlowSettings.getMaxOutstandingRequestBytes()).isEqualTo(10L);
  }

  @Test
  void testGetFlowControlSettings_presentInMap_pickSubscriptionSpecific() {
    DefaultSubscriberFactory factory =
        new DefaultSubscriberFactory(() -> "project", mockPubSubConfiguration);

    ConcurrentHashMap<ProjectSubscriptionName, FlowControlSettings> settingsMap =
        new ConcurrentHashMap<>();
    FlowControlSettings expectedFlowSettings =
        FlowControlSettings.newBuilder().setMaxOutstandingRequestBytes(10L).build();
    settingsMap.put(
        ProjectSubscriptionName.parse("projects/project/subscriptions/defaultSubscription1"),
        expectedFlowSettings);
    factory.setFlowControlSettingsMap(settingsMap);

    FlowControlSettings actualFlowSettings = factory.getFlowControlSettings("defaultSubscription1");
    assertThat(actualFlowSettings.getMaxOutstandingRequestBytes()).isEqualTo(10L);
    assertThat(actualFlowSettings.getMaxOutstandingElementCount()).isNull();
    assertThat(actualFlowSettings.getLimitExceededBehavior())
        .isEqualTo(FlowController.LimitExceededBehavior.Block);
  }

  @Test
  void testGetFlowControlSettings_notPresentInMap_pickGlobal() {
    DefaultSubscriberFactory factory =
        new DefaultSubscriberFactory(() -> "project", mockPubSubConfiguration);

    FlowControlSettings expectedFlowSettings =
        FlowControlSettings.newBuilder().setMaxOutstandingRequestBytes(10L).build();
    factory.setGlobalFlowControlSettings(expectedFlowSettings);

    FlowControlSettings actualFlowSettings = factory.getFlowControlSettings("defaultSubscription1");
    assertThat(actualFlowSettings.getMaxOutstandingRequestBytes()).isEqualTo(10L);
    assertThat(actualFlowSettings.getMaxOutstandingElementCount()).isNull();
    assertThat(actualFlowSettings.getLimitExceededBehavior())
        .isEqualTo(FlowController.LimitExceededBehavior.Block);
  }

  @Test
  void testGetMaxAckExtensionPeriod_userSetValue() {
    GcpProjectIdProvider projectIdProvider = () -> "project";
    DefaultSubscriberFactory factory =
        new DefaultSubscriberFactory(projectIdProvider, mockPubSubConfiguration);
    factory.setMaxAckExtensionPeriod(Duration.ofSeconds(1));

    assertThat(factory.getMaxAckExtensionPeriod("subscription-name"))
        .isEqualTo(Duration.ofSeconds(1));
  }

  @Test
  void testGetMaxAckExtensionPeriod_configurationIsPresent() {
    GcpProjectIdProvider projectIdProvider = () -> "project";
    DefaultSubscriberFactory factory =
        new DefaultSubscriberFactory(projectIdProvider, mockPubSubConfiguration);
    when(mockPubSubConfiguration.computeMaxAckExtensionPeriod(
            "subscription-name", projectIdProvider.getProjectId()))
        .thenReturn(1L);

    assertThat(factory.getMaxAckExtensionPeriod("subscription-name"))
        .isEqualTo(Duration.ofSeconds(1));
  }

  @Test
  void testGetMaxAckExtensionPeriod_newConfiguration() {
    GcpProjectIdProvider projectIdProvider = () -> "project";
    DefaultSubscriberFactory factory =
        new DefaultSubscriberFactory(projectIdProvider, this.pubSubConfig);

    assertThat(factory.getMaxAckExtensionPeriod("subscription-name")).isNull();
  }

  @Test
  void testGetMinDurationPerAckExtension_userSetValue() {
    GcpProjectIdProvider projectIdProvider = () -> "project";
    DefaultSubscriberFactory factory =
        new DefaultSubscriberFactory(projectIdProvider, mockPubSubConfiguration);
    when(mockPubSubConfiguration.computeMinDurationPerAckExtension(
            "subscription-name", projectIdProvider.getProjectId()))
        .thenReturn(1L);

    assertThat(factory.getMinDurationPerAckExtension("subscription-name"))
        .isEqualTo(Duration.ofSeconds(1));
  }

  @Test
  void testGetMinDurationPerAckExtension_factorySetValue() {
    GcpProjectIdProvider projectIdProvider = () -> "project";
    DefaultSubscriberFactory factory =
        new DefaultSubscriberFactory(projectIdProvider, mockPubSubConfiguration);

    when(mockPubSubConfiguration.computeMinDurationPerAckExtension(
            "subscription-name", projectIdProvider.getProjectId()))
        .thenReturn(3L);

    // subscription level setting is used when factory-level one is not provided
    assertThat(factory.getMinDurationPerAckExtension("subscription-name"))
        .isEqualTo(Duration.ofSeconds(3));

    // this setting should override the subscription-level one
    factory.setMinDurationPerAckExtension(Duration.ofSeconds(2));

    // factory-level setting is used even when subscription level one is provided
    assertThat(factory.getMinDurationPerAckExtension("subscription-name"))
        .isEqualTo(Duration.ofSeconds(2));
  }

  @Test
  void testGetMaxDurationPerAckExtension_factorySetValue() {
    GcpProjectIdProvider projectIdProvider = () -> "project";
    DefaultSubscriberFactory factory =
        new DefaultSubscriberFactory(projectIdProvider, mockPubSubConfiguration);

    when(mockPubSubConfiguration.computeMaxDurationPerAckExtension(
            "subscription-name", projectIdProvider.getProjectId()))
        .thenReturn(3L);

    // subscription level setting is used when factory-level one is not provided
    assertThat(factory.getMaxDurationPerAckExtension("subscription-name"))
        .isEqualTo(Duration.ofSeconds(3));

    // this setting should override the subscription-level one
    factory.setMaxDurationPerAckExtension(Duration.ofSeconds(2));

    // factory-level setting is used even when subscription level one is provided
    assertThat(factory.getMaxDurationPerAckExtension("subscription-name"))
        .isEqualTo(Duration.ofSeconds(2));
  }

  @Test
  void testGetMinDurationPerAckExtension_newConfiguration() {
    GcpProjectIdProvider projectIdProvider = () -> "project";
    DefaultSubscriberFactory factory =
        new DefaultSubscriberFactory(projectIdProvider, this.pubSubConfig);

    assertThat(factory.getMinDurationPerAckExtension("subscription-name")).isNull();
  }

  @Test
  void testGetMaxDurationPerAckExtension_userSetValue() {
    GcpProjectIdProvider projectIdProvider = () -> "project";
    DefaultSubscriberFactory factory =
        new DefaultSubscriberFactory(projectIdProvider, mockPubSubConfiguration);
    when(mockPubSubConfiguration.computeMaxDurationPerAckExtension(
            "subscription-name", projectIdProvider.getProjectId()))
        .thenReturn(2L);

    assertThat(factory.getMaxDurationPerAckExtension("subscription-name"))
        .isEqualTo(Duration.ofSeconds(2));
  }

  @Test
  void testGetMaxDurationPerAckExtension_newConfiguration() {
    GcpProjectIdProvider projectIdProvider = () -> "project";
    DefaultSubscriberFactory factory =
        new DefaultSubscriberFactory(projectIdProvider, this.pubSubConfig);

    assertThat(factory.getMaxDurationPerAckExtension("subscription-name")).isNull();
  }

  @Test
  void testGetParallelPullCount_userSetValue() {
    GcpProjectIdProvider projectIdProvider = () -> "project";
    DefaultSubscriberFactory factory =
        new DefaultSubscriberFactory(projectIdProvider, mockPubSubConfiguration);
    factory.setParallelPullCount(1);

    assertThat(factory.getPullCount("subscription-name")).isEqualTo(1);
  }

  @Test
  void testGetParallelPullCount_configurationIsPresent() {
    GcpProjectIdProvider projectIdProvider = () -> "project";
    DefaultSubscriberFactory factory =
        new DefaultSubscriberFactory(projectIdProvider, mockPubSubConfiguration);
    when(mockPubSubConfiguration.computeParallelPullCount(
            "subscription-name", projectIdProvider.getProjectId()))
        .thenReturn(1);

    assertThat(factory.getPullCount("subscription-name")).isEqualTo(1);
  }

  @Test
  void testGetParallelPullCount_newConfiguration() {
    GcpProjectIdProvider projectIdProvider = () -> "project";
    DefaultSubscriberFactory factory =
        new DefaultSubscriberFactory(projectIdProvider, this.pubSubConfig);

    assertThat(factory.getPullCount("subscription-name")).isNull();
  }

  @Test
  void testGetPullEndpoint_userSetValue() {
    GcpProjectIdProvider projectIdProvider = () -> "project";
    DefaultSubscriberFactory factory =
        new DefaultSubscriberFactory(projectIdProvider, mockPubSubConfiguration);
    factory.setPullEndpoint("my-endpoint");

    assertThat(factory.getPullEndpoint("subscription-name")).isEqualTo("my-endpoint");
  }

  @Test
  void testGetPullEndpoint_configurationIsPresent() {
    GcpProjectIdProvider projectIdProvider = () -> "project";
    DefaultSubscriberFactory factory =
        new DefaultSubscriberFactory(() -> "project", mockPubSubConfiguration);
    when(mockPubSubConfiguration.computePullEndpoint(
            "subscription-name", projectIdProvider.getProjectId()))
        .thenReturn("my-endpoint");

    assertThat(factory.getPullEndpoint("subscription-name")).isEqualTo("my-endpoint");
  }

  @Test
  void testGetPullEndpoint_newConfiguration() {
    DefaultSubscriberFactory factory =
        new DefaultSubscriberFactory(() -> "project", this.pubSubConfig);

    assertThat(factory.getPullEndpoint("subscription-name")).isNull();
  }

  @Test
  void testBuildGlobalSubscriberStubSettings_pullEndpoint_pickUserProvidedBean()
      throws IOException {
    DefaultSubscriberFactory factory =
        new DefaultSubscriberFactory(() -> "project", this.pubSubConfig);
    factory.setPullEndpoint("my-endpoint");
    SubscriberStubSettings globalSubscriberSettings = factory.buildGlobalSubscriberStubSettings();
    assertThat(globalSubscriberSettings.getEndpoint()).isEqualTo("my-endpoint");
  }

  @Test
  void testBuildGlobalSubscriberStubSettings_pullEndpoint_pickGlobalConfiguration()
      throws IOException {
    DefaultSubscriberFactory factory =
        new DefaultSubscriberFactory(() -> "project", mockPubSubConfiguration);
    when(mockPubSubConfiguration.getSubscriber()).thenReturn(mockSubscriber);
    when(mockSubscriber.getPullEndpoint()).thenReturn("my-endpoint");

    SubscriberStubSettings subscriberStubSettings = factory.buildGlobalSubscriberStubSettings();
    assertThat(subscriberStubSettings.getEndpoint()).isEqualTo("my-endpoint");
  }

  @Test
  void testBuildSubscriberStubSettings_retryableCodes_pickUserProvidedValue()
      throws IllegalAccessException, IOException {
    GcpProjectIdProvider projectIdProvider = () -> "project";
    DefaultSubscriberFactory factory =
        new DefaultSubscriberFactory(projectIdProvider, this.pubSubConfig);
    factory.setRetryableCodes(new Code[] {Code.INTERNAL});

    assertThat(FieldUtils.readField(factory, "retryableCodes", true))
        .isEqualTo(new Code[] {Code.INTERNAL});

    SubscriberStubSettings settings = factory.buildSubscriberStubSettings("someSubscription");
    assertThat(settings.pullSettings().getRetryableCodes()).containsExactly(Code.INTERNAL);
  }

  @Test
  void testBuildSubscriberStubSettings_retryableCodes_pickConfiguration()
      throws IllegalAccessException, IOException {
    GcpProjectIdProvider projectIdProvider = () -> "project";
    DefaultSubscriberFactory factory =
        new DefaultSubscriberFactory(projectIdProvider, mockPubSubConfiguration);
    when(mockPubSubConfiguration.computeRetryableCodes(
            "someSubscription", projectIdProvider.getProjectId()))
        .thenReturn(new Code[] {Code.INTERNAL});

    assertThat(FieldUtils.readField(factory, "retryableCodes", true)).isNull();

    SubscriberStubSettings settings = factory.buildSubscriberStubSettings("someSubscription");
    assertThat(settings.pullSettings().getRetryableCodes()).containsExactly(Code.INTERNAL);
  }

  @Test
  void testBuildGlobalSubscriberStubSettings_retryableCodes_userProvidedValue()
      throws IOException, IllegalAccessException {
    GcpProjectIdProvider projectIdProvider = () -> "project";
    DefaultSubscriberFactory factory =
        new DefaultSubscriberFactory(projectIdProvider, this.pubSubConfig);
    factory.setRetryableCodes(new Code[] {Code.INTERNAL});

    assertThat(FieldUtils.readField(factory, "retryableCodes", true))
        .isEqualTo(new Code[] {Code.INTERNAL});

    SubscriberStubSettings settings = factory.buildGlobalSubscriberStubSettings();
    assertThat(settings.pullSettings().getRetryableCodes()).containsExactly(Code.INTERNAL);
  }

  @Test
  void testBuildGlobalSubscriberStubSettings_retryableCodes_pickConfiguration() throws IOException {
    GcpProjectIdProvider projectIdProvider = () -> "project";
    DefaultSubscriberFactory factory =
        new DefaultSubscriberFactory(projectIdProvider, mockPubSubConfiguration);
    when(mockPubSubConfiguration.getSubscriber()).thenReturn(mockSubscriber);
    when(mockSubscriber.getRetryableCodes()).thenReturn(new Code[] {Code.INTERNAL});

    SubscriberStubSettings settings = factory.buildGlobalSubscriberStubSettings();
    assertThat(settings.pullSettings().getRetryableCodes()).containsExactly(Code.INTERNAL);
  }

  @Test
  void createSubscriberStubSucceeds() {

    when(this.mockTransportChannel.getEmptyCallContext()).thenReturn(this.mockApiCallContext);
    when(this.mockApiCallContext.withCredentials(any())).thenReturn(this.mockApiCallContext);
    when(this.mockApiCallContext.withTransportChannel(any())).thenReturn(this.mockApiCallContext);
    when(this.mockApiCallContext.withEndpointContext(any())).thenReturn(this.mockApiCallContext);

    GcpProjectIdProvider projectIdProvider = () -> "project";
    DefaultSubscriberFactory factory =
        new DefaultSubscriberFactory(projectIdProvider, this.pubSubConfig);
    factory.setChannelProvider(FixedTransportChannelProvider.create(this.mockTransportChannel));
    factory.setCredentialsProvider(NoCredentials::getInstance);

    SubscriberStub stub = factory.createSubscriberStub("unusedSubscription");
    assertThat(stub.isShutdown()).isFalse();
  }

  @Test
  void createSubscriberStubFailsOnBadCredentials() throws IOException {
    GcpProjectIdProvider projectIdProvider = () -> "project";
    DefaultSubscriberFactory factory =
        new DefaultSubscriberFactory(projectIdProvider, this.pubSubConfig);
    factory.setChannelProvider(FixedTransportChannelProvider.create(this.mockTransportChannel));

    CredentialsProvider mockCredentialsProvider = mock(CredentialsProvider.class);
    factory.setCredentialsProvider(mockCredentialsProvider);

    when(mockCredentialsProvider.getCredentials()).thenThrow(new IOException("boom"));

    assertThatThrownBy(() -> factory.createSubscriberStub("unusedSubscription"))
        .isInstanceOf(PubSubException.class)
        .hasMessageContaining("Error creating the SubscriberStub");
  }

  @Test
  void testNewSubscriber_shouldNotAddToHealthCheck() {
    ProjectSubscriptionName subscriptionName =
        ProjectSubscriptionName.of("angeldust", "midnight cowboy");

    when(healthTrackerRegistry.isTracked(subscriptionName)).thenReturn(true);

    DefaultSubscriberFactory factory =
        new DefaultSubscriberFactory(() -> "angeldust", pubSubConfig);
    factory.setCredentialsProvider(this.credentialsProvider);
    factory.setHealthTrackerRegistry(healthTrackerRegistry);

    Subscriber subscriber = factory.createSubscriber("midnight cowboy", (message, consumer) -> {});
    assertThat(subscriber.getSubscriptionNameString())
        .isEqualTo("projects/angeldust/subscriptions/midnight cowboy");

    verify(healthTrackerRegistry, times(1)).isTracked(subscriptionName);
    verify(healthTrackerRegistry, times(0)).wrap(eq(subscriptionName), any());
  }

  @Test
  void testNewSubscriber_shouldAddToHealthCheck() {
    ProjectSubscriptionName subscriptionName =
        ProjectSubscriptionName.of("angeldust", "midnight cowboy");

    when(healthTrackerRegistry.isTracked(subscriptionName)).thenReturn(false);

    DefaultSubscriberFactory factory =
        new DefaultSubscriberFactory(() -> "angeldust", pubSubConfig);
    factory.setCredentialsProvider(this.credentialsProvider);
    factory.setHealthTrackerRegistry(healthTrackerRegistry);

    Subscriber subscriber = factory.createSubscriber("midnight cowboy", (message, consumer) -> {});
    assertThat(subscriber.getSubscriptionNameString())
        .isEqualTo("projects/angeldust/subscriptions/midnight cowboy");

    verify(healthTrackerRegistry).isTracked(subscriptionName);
    verify(healthTrackerRegistry).wrap(any(), any());
    verify(healthTrackerRegistry).addListener(any());
  }

  @Test
  void createSubscriberUsesCustomizersInOrder() {
    final AtomicInteger counter = new AtomicInteger(1);
    DefaultSubscriberFactory factory =
        new DefaultSubscriberFactory(() -> "angeldust", pubSubConfig);

    SubscriberCustomizer c1 =
        (pb, t) -> {
          assertThat(counter.getAndIncrement()).isEqualTo(1);
        };
    SubscriberCustomizer c2 =
        (pb, t) -> {
          assertThat(counter.getAndIncrement()).isEqualTo(2);
        };
    SubscriberCustomizer c3 =
        (pb, t) -> {
          assertThat(counter.getAndIncrement()).isEqualTo(3);
        };

    factory.setCustomizers(Arrays.asList(c1, c2, c3));
    factory.createSubscriber("midnight cowboy", (message, consumer) -> {});

    assertThat(counter).hasValue(4);
  }

  @Test
  void createSubscriberWithExplicitNullCustomizersFails() {
    DefaultSubscriberFactory factory =
        new DefaultSubscriberFactory(() -> "angeldust", pubSubConfig);

    Assertions.assertThatThrownBy(() -> factory.setCustomizers(null))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("Non-null customizers expected");
  }

  @Test
  void buildSubscriberStubSettingsUsesGlobalAndPerSubscriptionUniverseDomain() throws IOException {
    PubSubConfiguration config = new PubSubConfiguration();
    config.getSubscriber().setUniverseDomain("global.example.com");
    PubSubConfiguration.Subscriber selective = new PubSubConfiguration.Subscriber();
    selective.setUniverseDomain("selective.example.com");
    config.setSubscription(Collections.singletonMap("custom-sub", selective));
    config.initialize("angeldust");

    DefaultSubscriberFactory factory = new DefaultSubscriberFactory(() -> "angeldust", config);
    factory.setCredentialsProvider(NoCredentialsProvider.create());

    SubscriberStubSettings healthCheckStub =
        factory.buildSubscriberStubSettings("spring-cloud-gcp-healthcheck-123");
    assertThat(healthCheckStub.getUniverseDomain()).isEqualTo("global.example.com");
    assertThat(healthCheckStub.getEndpoint()).isEqualTo("pubsub.global.example.com:443");

    SubscriberStubSettings selectiveStub = factory.buildSubscriberStubSettings("custom-sub");
    assertThat(selectiveStub.getUniverseDomain()).isEqualTo("selective.example.com");
    assertThat(selectiveStub.getEndpoint()).isEqualTo("pubsub.selective.example.com:443");
  }

  @Test
  void buildGlobalSubscriberStubSettingsUsesConfiguredUniverseDomain() throws IOException {
    PubSubConfiguration config = new PubSubConfiguration();
    config.getSubscriber().setUniverseDomain("global.example.com");
    config.initialize("angeldust");

    DefaultSubscriberFactory factory = new DefaultSubscriberFactory(() -> "angeldust", config);
    factory.setCredentialsProvider(NoCredentialsProvider.create());

    SubscriberStubSettings globalStub = factory.buildGlobalSubscriberStubSettings();
    assertThat(globalStub.getUniverseDomain()).isEqualTo("global.example.com");
    assertThat(globalStub.getEndpoint()).isEqualTo("pubsub.global.example.com:443");
  }

  @Test
  void buildSubscriberStubSettingsFallsBackToPublisherUniverseDomain() throws IOException {
    PubSubConfiguration config = new PubSubConfiguration();
    config.getPublisher().setUniverseDomain("pub.example.com");
    config.initialize("angeldust");

    DefaultSubscriberFactory factory = new DefaultSubscriberFactory(() -> "angeldust", config);
    factory.setCredentialsProvider(NoCredentialsProvider.create());

    SubscriberStubSettings healthCheckStub =
        factory.buildSubscriberStubSettings("spring-cloud-gcp-healthcheck-123");
    assertThat(healthCheckStub.getUniverseDomain()).isEqualTo("pub.example.com");
    assertThat(healthCheckStub.getEndpoint()).isEqualTo("pubsub.pub.example.com:443");

    SubscriberStubSettings globalStub = factory.buildGlobalSubscriberStubSettings();
    assertThat(globalStub.getUniverseDomain()).isEqualTo("pub.example.com");
    assertThat(globalStub.getEndpoint()).isEqualTo("pubsub.pub.example.com:443");
  }

  @Test
  void buildSubscriberStubSettingsFallsBackToSinglePerSubscriptionUniverseDomain()
      throws IOException {
    PubSubConfiguration config = new PubSubConfiguration();
    PubSubConfiguration.Subscriber selective = new PubSubConfiguration.Subscriber();
    selective.setUniverseDomain("selective.example.com");
    config.setSubscription(Collections.singletonMap("custom-sub", selective));
    config.initialize("angeldust");

    DefaultSubscriberFactory factory = new DefaultSubscriberFactory(() -> "angeldust", config);
    factory.setCredentialsProvider(NoCredentialsProvider.create());

    SubscriberStubSettings healthCheckStub =
        factory.buildSubscriberStubSettings("spring-cloud-gcp-healthcheck-123");
    assertThat(healthCheckStub.getUniverseDomain()).isEqualTo("selective.example.com");
    assertThat(healthCheckStub.getEndpoint()).isEqualTo("pubsub.selective.example.com:443");
  }

  @Test
  void buildSubscriberStubSettingsFailsClosedOnConflictingPerSubscriptionUniverseDomains()
      throws IOException {
    PubSubConfiguration config = new PubSubConfiguration();
    PubSubConfiguration.Subscriber subA = new PubSubConfiguration.Subscriber();
    subA.setUniverseDomain("a.example.com");
    PubSubConfiguration.Subscriber subB = new PubSubConfiguration.Subscriber();
    subB.setUniverseDomain("b.example.com");
    Map<String, PubSubConfiguration.Subscriber> subs = new HashMap<>();
    subs.put("sub-a", subA);
    subs.put("sub-b", subB);
    config.setSubscription(subs);
    config.initialize("angeldust");

    DefaultSubscriberFactory factory = new DefaultSubscriberFactory(() -> "angeldust", config);
    factory.setCredentialsProvider(NoCredentialsProvider.create());

    assertThat(factory.buildSubscriberStubSettings("sub-a").getUniverseDomain())
        .isEqualTo("a.example.com");
    assertThat(factory.buildSubscriberStubSettings("sub-b").getUniverseDomain())
        .isEqualTo("b.example.com");
    Assertions.assertThatThrownBy(
            () -> factory.buildSubscriberStubSettings("spring-cloud-gcp-healthcheck-123"))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("Conflicting per-subscription universe domains");
  }

  @Test
  void blankPerSubscriptionAndFactoryOverridesFallBackToGlobalUniverseDomainAndEndpoint()
      throws IOException {
    PubSubConfiguration config = new PubSubConfiguration();
    config.getSubscriber().setUniverseDomain("global.example.com");
    config.getSubscriber().setPullEndpoint("global-endpoint.example.com:443");
    PubSubConfiguration.Subscriber selective = new PubSubConfiguration.Subscriber();
    selective.setUniverseDomain("");
    selective.setPullEndpoint("   ");
    config.setSubscription(Collections.singletonMap("custom-sub", selective));
    config.initialize("angeldust");

    DefaultSubscriberFactory factory = new DefaultSubscriberFactory(() -> "angeldust", config);
    factory.setCredentialsProvider(NoCredentialsProvider.create());
    factory.setUniverseDomain(" ");
    factory.setPullEndpoint("");

    SubscriberStubSettings selectiveStub = factory.buildSubscriberStubSettings("custom-sub");
    assertThat(selectiveStub.getUniverseDomain()).isEqualTo("global.example.com");
    assertThat(selectiveStub.getEndpoint()).isEqualTo("global-endpoint.example.com:443");

    SubscriberStubSettings globalStub = factory.buildGlobalSubscriberStubSettings();
    assertThat(globalStub.getUniverseDomain()).isEqualTo("global.example.com");
    assertThat(globalStub.getEndpoint()).isEqualTo("global-endpoint.example.com:443");
  }
}
