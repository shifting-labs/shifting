/*
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
// swiftformat:options --ifdef no-indent
#if canImport(Network)
import Foundation
import Network
import Security

public enum LinkTLS {
  /// The phone's side: TLS 1.3 that takes the Mac's self-signed certificate and reports its hash, which the welcome must sign.
  public static func clientParameters(certificate: @escaping @Sendable (Data) -> Void) -> NWParameters {
    let tls = NWProtocolTLS.Options()
    sec_protocol_options_set_min_tls_protocol_version(tls.securityProtocolOptions, .TLSv13)
    sec_protocol_options_set_verify_block(tls.securityProtocolOptions, { _, trust, complete in
      guard let chain = SecTrustCopyCertificateChain(sec_trust_copy_ref(trust).takeRetainedValue()) as? [SecCertificate],
            let leaf = chain.first
      else {
        complete(false)
        return
      }
      certificate(LinkProtocol.certificateHash(SecCertificateCopyData(leaf) as Data))
      complete(true)
    }, DispatchQueue.global())
    return parameters(tls)
  }

  /// The Mac's side: its own identity, TLS 1.3, and connections from the local network only.
  public static func serverParameters(identity: SecIdentity) -> NWParameters? {
    let tls = NWProtocolTLS.Options()
    guard let local = sec_identity_create(identity) else { return nil }
    sec_protocol_options_set_local_identity(tls.securityProtocolOptions, local)
    sec_protocol_options_set_min_tls_protocol_version(tls.securityProtocolOptions, .TLSv13)
    let parameters = parameters(tls)
    parameters.acceptLocalOnly = true
    return parameters
  }

  private static func parameters(_ tls: NWProtocolTLS.Options) -> NWParameters {
    let tcp = NWProtocolTCP.Options()
    tcp.enableKeepalive = true
    tcp.keepaliveIdle = 15
    let parameters = NWParameters(tls: tls, tcp: tcp)
    parameters.includePeerToPeer = false
    return parameters
  }
}
#endif
