/*
 * Unless explicitly stated otherwise all files in this repository are licensed
 * under the Apache-2.0 License.
 *
 * This product includes software developed at Datadog
 * (https://www.datadoghq.com/). Copyright 2026 Datadog, Inc.
 */

package com.datadog.ddwaf.exception;

/** Indicates that context creation was rejected because its WAF handle is closing or closed. */
public final class WafHandleRetiredException extends IllegalStateException {
  public WafHandleRetiredException() {
    super("This WafHandle is no longer online");
  }
}
