package org.hibernate.orm.test.mapping.generated;

import org.hibernate.engine.spi.ManagedComposite;
import org.hibernate.engine.spi.ManagedEntity;

import org.hibernate.testing.bytecode.enhancement.EnhancementOptions;
import org.hibernate.testing.bytecode.enhancement.extension.BytecodeEnhanced;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

@BytecodeEnhanced
@EnhancementOptions(inlineDirtyChecking = true, extendedEnhancement = true)
class GeneratedEmbeddableChangeAfterFlushEnhancedTest extends GeneratedEmbeddableChangeAfterFlushTest {

	@Test
	void enhanced() {
		assertThat( ManagedEntity.class ).isAssignableFrom(
				DbTimestampEntity.class,
				VmTimestampEntity.class,
				InsertTimestampEntity.class,
				InsertGeneratedEntity.class,
				InsertUpdateGeneratedEntity.class
		);
		assertThat( ManagedComposite.class ).isAssignableFrom(
				DbTimestampAudit.class,
				VmTimestampAudit.class,
				InsertTimestampAudit.class,
				InsertGeneratedAudit.class,
				InsertUpdateGeneratedAudit.class
		);
	}
}
