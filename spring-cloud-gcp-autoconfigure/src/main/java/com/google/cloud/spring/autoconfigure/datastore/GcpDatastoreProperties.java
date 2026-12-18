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

import com.google.cloud.spring.core.Credentials;
import com.google.cloud.spring.core.CredentialsSupplier;
import com.google.cloud.spring.core.GcpScope;
import com.google.cloud.spring.core.Retry;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.NestedConfigurationProperty;

/**
 * Properties for configuring Cloud Datastore.
 *
 * @since 1.1
 */
@ConfigurationProperties("spring.cloud.gcp.datastore")
public class GcpDatastoreProperties implements CredentialsSupplier {

  /** Overrides the GCP OAuth2 credentials specified in the Core module. */
  @NestedConfigurationProperty
  private final Credentials credentials = new Credentials(GcpScope.DATASTORE.getUrl());

  /** Properties to auto configure a local Datastore Emulator. */
  @NestedConfigurationProperty private final EmulatorSettings emulator = new EmulatorSettings();

  /** The host and port of a Datastore emulator as the following example: localhost:8081. */
  private String host;

  private String projectId;

  private String databaseId;

  private String namespace;

  /** Whether skip the insertion if the value is null */
  private boolean skipNullValue;

  /** Whether to use HTTP/JSON transport instead of gRPC for Cloud Datastore. */
  private boolean useHttpJson;

  /** HTTP timeouts, ignored when using gRPC. */
  private final Timeout timeout = new Timeout();

  /** Overrides for the Datastore client's retry settings. */
  @NestedConfigurationProperty private Retry retry;

  /**
   * Maximum number of Datastore clients to cache when using dynamic namespaces. Defaults to 100.
   */
  private int cacheCapacity = 100;

  @Override
  public Credentials getCredentials() {
    return this.credentials;
  }

  public EmulatorSettings getEmulator() {
    return this.emulator;
  }

  public String getProjectId() {
    return this.projectId;
  }

  public void setProjectId(String projectId) {
    this.projectId = projectId;
  }

  public String getDatabaseId() {
    return databaseId;
  }

  public void setDatabaseId(String databaseId) {
    this.databaseId = databaseId;
  }

  public String getNamespace() {
    return this.namespace;
  }

  public void setNamespace(String namespace) {
    this.namespace = namespace;
  }

  public String getHost() {
    return this.host;
  }

  public void setHost(String host) {
    this.host = host;
  }

  public boolean isSkipNullValue() {
    return skipNullValue;
  }

  public void setSkipNullValue(boolean skipNullValue) {
    this.skipNullValue = skipNullValue;
  }

  /**
   * Returns whether to use HTTP/JSON transport instead of gRPC for Cloud Datastore.
   *
   * @return {@code true} if HTTP/JSON transport is enabled; {@code false} otherwise.
   */
  public boolean isUseHttpJson() {
    return useHttpJson;
  }

  /**
   * Sets whether to use HTTP/JSON transport instead of gRPC for Cloud Datastore.
   *
   * @param useHttpJson {@code true} to use HTTP/JSON transport; {@code false} to use gRPC.
   */
  public void setUseHttpJson(boolean useHttpJson) {
    this.useHttpJson = useHttpJson;
  }

  /**
   * Returns the maximum number of Datastore clients to cache when using dynamic namespaces.
   *
   * @return the cache capacity.
   */
  public int getCacheCapacity() {
    return this.cacheCapacity;
  }

  /**
   * Sets the maximum number of Datastore clients to cache when using dynamic namespaces.
   *
   * @param cacheCapacity the cache capacity to set.
   */
  public void setCacheCapacity(int cacheCapacity) {
    this.cacheCapacity = cacheCapacity;
  }

  public Timeout getTimeout() {
    return this.timeout;
  }

  public Retry getRetry() {
    return this.retry;
  }

  public void setRetry(Retry retry) {
    this.retry = retry;
  }

  /** Timeouts for the HTTP/JSON transport. */
  public static class Timeout {

    /** Time in milliseconds to establish an HTTP connection. */
    private Integer connectTimeoutMs;

    /** Time in milliseconds to wait for data on an established HTTP connection. */
    private Integer readTimeoutMs;

    public Integer getConnectTimeoutMs() {
      return this.connectTimeoutMs;
    }

    public void setConnectTimeoutMs(Integer connectTimeoutMs) {
      this.connectTimeoutMs = connectTimeoutMs;
    }

    public Integer getReadTimeoutMs() {
      return this.readTimeoutMs;
    }

    public void setReadTimeoutMs(Integer readTimeoutMs) {
      this.readTimeoutMs = readTimeoutMs;
    }
  }
}
