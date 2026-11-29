package org.hibernate.orm.test.mapping.generated;

import org.hibernate.engine.spi.ManagedComposite;
import org.hibernate.engine.spi.ManagedEntity;

import org.hibernate.testing.bytecode.enhancement.EnhancementOptions;
import org.hibernate.testing.bytecode.enhancement.extension.BytecodeEnhanced;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

@BytecodeEnhanced
@EnhancementOptions(inlineDirtyChecking = true, extendedEnhancement = true)
class GeneratedEmbeddableInstanceEnhancedTest extends GeneratedEmbeddableInstanceTest {

	@Test
	void enhanced() {
		assertThat( ManagedEntity.class ).isAssignableFrom(
				VmTimestampEntity.class,
				DbTimestampEntity.class,
				GeneratedEntity.class,
				CollectionEntity.class,
				PolymorphicVmEntity.class,
				PolymorphicDbEntity.class
		);
		assertThat( ManagedComposite.class ).isAssignableFrom(
				VmTimestampAudit.class,
				DbTimestampAudit.class,
				GeneratedAudit.class,
				CollectionAudit.class,
				UserVmAudit.class,
				UserDbAudit.class
		);
	}
}
