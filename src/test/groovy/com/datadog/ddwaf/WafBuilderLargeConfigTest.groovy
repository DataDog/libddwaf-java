/*
 * Unless explicitly stated otherwise all files in this repository are licensed
 * under the Apache-2.0 License.
 *
 * This product includes software developed at Datadog
 * (https://www.datadoghq.com/). Copyright 2021 Datadog, Inc.
 */

package com.datadog.ddwaf

import org.junit.Test

/** Configs with containers over 65535 entries or over the native element budget (1000000). */
class WafBuilderLargeConfigTest implements WafTrait {

  @Test
  void 'rules_data list with more than 65535 entries is fully loaded'() {
    assertFullyLoaded(ipEntries(70_000))
  }

  @Test
  void 'rules_data array with more than 65535 entries is fully loaded'() {
    assertFullyLoaded(ipEntries(70_000) as Object[])
  }

  @Test
  void 'map with more than 65535 entries is fully converted'() {
    final config = (0..<70_000).collectEntries { [("unknown_$it" as String): 0] }
    config.rules_data = ipData(ipEntries(1))
    builder.addOrUpdateConfig('rules', IP_MATCH_RULE)
    wafDiagnostics = builder.addOrUpdateConfig('data', config)
    handle = builder.buildWafHandleInstance()

    assert runWithIp(ip(0)) == Waf.Result.MATCH
  }

  @Test
  void 'running out of the element budget keeps only complete rules_data entries'() {
    builder.addOrUpdateConfig('rules', IP_MATCH_RULE)
    // the entries from index 5 on have expired, so they match only if their expiration is lost
    final entries = ipEntries(5) + (5..<10).collect { [value: ip(it), expiration: 1L] }

    // 15 elements left are 5 whole entries; with 16 and 17 the budget runs out inside the sixth
    [15, 16, 17].each { remaining ->
      final path = "data-$remaining" as String
      final err = captureStderr {
        wafDiagnostics = builder.addOrUpdateConfig(path, configLeaving(remaining, entries))
      }
      assert wafDiagnostics.rulesData.loaded == ['ips'] : "remaining $remaining"
      final warnings = warningsAbout(err, path)
      assert warnings.size() == 1 : "remaining $remaining"
      assert warnings[0].contains('1000000')

      handle = builder.buildWafHandleInstance()
      assert runWithIp(ip(0)) == Waf.Result.MATCH : "remaining $remaining"
      assert runWithIp(ip(4)) == Waf.Result.MATCH : "remaining $remaining"
      assert runWithIp(ip(5)) == Waf.Result.OK : "remaining $remaining"
      handle.close()
      builder.removeConfig(path)
    }
  }

  @Test
  void 'using exactly the element budget truncates nothing'() {
    builder.addOrUpdateConfig('rules', IP_MATCH_RULE)
    final err = captureStderr {
      wafDiagnostics = builder.addOrUpdateConfig('data', configLeaving(30, ipEntries(10)))
    }
    assert warningsAbout(err, 'data').empty
    handle = builder.buildWafHandleInstance()

    assert runWithIp(ip(9)) == Waf.Result.MATCH
  }

  private static final Map IP_MATCH_RULE = [
    version: '2.1',
    rules: [
      [
        id: 'ip_rule',
        name: 'Block IPs',
        tags: [type: 'block_ip', category: 'security_response'],
        conditions: [
          [
            operator: 'ip_match',
            parameters: [inputs: [[address: 'http.client_ip']], data: 'ips']
          ]
        ]
      ]
    ]
  ]

  private static String ip(int index) {
    "10.${(index >> 16) & 0xff}.${(index >> 8) & 0xff}.${index & 0xff}"
  }

  private static List<Map> ipEntries(int count) {
    (0..<count).collect { [value: ip(it), expiration: Long.MAX_VALUE] }
  }

  private static List<Map> ipData(Object entries) {
    [[id: 'ips', type: 'ip_with_expiration', data: entries]]
  }

  /** Config whose padding leaves {@code remaining} elements of the 1000000 budget for the entries. */
  private static Map configLeaving(int remaining, List<Map> entries) {
    // root map, padding array, rules_data list, its only item, id, type and data list
    final otherElements = 7
    [
      padding: new Object[1_000_000 - otherElements - remaining], // nulls are the fastest to convert
      rules_data: ipData(entries)
    ]
  }

  private void assertFullyLoaded(Object entries) {
    builder.addOrUpdateConfig('rules', IP_MATCH_RULE)
    wafDiagnostics = builder.addOrUpdateConfig('data', [rules_data: ipData(entries)])
    handle = builder.buildWafHandleInstance()

    assert runWithIp(ip(0)) == Waf.Result.MATCH
    assert runWithIp(ip(65_535)) == Waf.Result.MATCH
    assert runWithIp(ip(69_999)) == Waf.Result.MATCH
    assert runWithIp(ip(70_000)) == Waf.Result.OK
  }

  /** Uses a new context each time: once a rule matches, it is not evaluated again in its context. */
  private Waf.Result runWithIp(String ip) {
    final ipContext = new WafContext(handle)
    try {
      ipContext.run(['http.client_ip': ip], limits, metrics).result
    } finally {
      ipContext.close()
    }
  }

  private static String captureStderr(Closure action) {
    final original = System.err
    final captured = new ByteArrayOutputStream()
    System.err = new PrintStream(captured, true)
    try {
      action()
    } finally {
      System.err = original
    }
    captured.toString()
  }

  private static List<String> warningsAbout(String log, String path) {
    log.readLines().findAll { it.contains(' WARN ') && it.contains("'$path'") }
  }
}
