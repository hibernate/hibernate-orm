package org.hibernate.orm.test.mapping.generated;

import org.hibernate.engine.spi.ManagedComposite;
import org.hibernate.engine.spi.ManagedEntity;

import org.hibernate.testing.bytecode.enhancement.EnhancementOptions;
import org.hibernate.testing.bytecode.enhancement.extension.BytecodeEnhanced;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

@BytecodeEnhanced
@EnhancementOptions(inlineDirtyChecking = true, extendedEnhancement = true)
class InsertGeneratedEmbeddableUpdateEnhancedTest extends InsertGeneratedEmbeddableUpdateTest {

	@Test
	void enhanced() {
		assertThat( ManagedEntity.class ).isAssignableFrom(
				CreationTimestampEntity.class,
				DbInsertTimestampEntity.class,
				VmInsertTimestampEntity.class,
				CreationUpdateTimestampEntity.class,
				MixedTimingEntity.class
		);
		assertThat( ManagedComposite.class ).isAssignableFrom(
				CreationTimestampAudit.class,
				DbInsertTimestampAudit.class,
				VmInsertTimestampAudit.class,
				CreationUpdateTimestampAudit.class,
				MixedTimingAudit.class
		);
	}
}
