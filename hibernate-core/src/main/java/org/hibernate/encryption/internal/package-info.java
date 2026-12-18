/// Mapping and runtime support for [encrypted attributes][org.hibernate.annotations.Encrypted].
///
/// Each [EncryptionMapping] describes one column at boot time. The session
/// factory builds an [EncryptionPlan] that assigns each attribute an encryption
/// context and, where configured, a [BlindIndex] for equality comparisons.
/// [EncryptedJdbcType] encrypts values on binding and authenticates and
/// decrypts them on extraction.
///
/// [KeySource] requests master keys from the configured [key manager][KeyManager].
/// [EncryptionKeys] holds the operations for shared data in the session factory.
/// [SessionEncryptionKeys] keeps tenant-specific operations in the session and
/// records which key the transaction uses for writes during [key rotation][KeyRotationPhase].
@Internal
package org.hibernate.encryption.internal;

import org.hibernate.Internal;
import org.hibernate.encryption.spi.KeyManager;
