package org.hibernate.orm.test.foreignkeys.sorting;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinColumns;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.SecondaryTable;
import jakarta.persistence.Table;

import org.hibernate.MappingException;
import org.hibernate.orm.test.boot.MetadataBuildingTestHelper;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.util.ServiceRegistryUtil;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// Named FK targets must identify one unambiguous table-local column set.
///
/// @author Steve Ebersole
@Jira("https://hibernate.atlassian.net/browse/HHH-20497")
class InvalidForeignKeyTargetTest {
	@Test
	void rejectsEquallyRankedSecondaryTargets() {
		try ( var registry = ServiceRegistryUtil.serviceRegistryBuilder().build() ) {
			assertThatThrownBy( () -> MetadataBuildingTestHelper.buildMetadata( registry, Target.class, AmbiguousOwner.class ) )
					.isInstanceOf( MappingException.class )
					.hasMessageContaining( "Ambiguous foreign key target" )
					.hasMessageContaining( "code" );
		}
	}

	@Test
	void rejectsDuplicateNamedTargets() {
		try ( var registry = ServiceRegistryUtil.serviceRegistryBuilder().build() ) {
			assertThatThrownBy( () -> MetadataBuildingTestHelper.buildMetadata( registry, Target.class, DuplicateOwner.class ) )
					.isInstanceOf( MappingException.class )
					.hasMessageContaining( "Duplicate foreign key target column" )
					.hasMessageContaining( "code" );
		}
	}

	@Test
	void rejectsMissingNamedTarget() {
		try ( var registry = ServiceRegistryUtil.serviceRegistryBuilder().build() ) {
			assertThatThrownBy( () -> MetadataBuildingTestHelper.buildMetadata( registry, Target.class, MissingOwner.class ) )
					.isInstanceOf( MappingException.class )
					.hasMessageContaining( "absent_column" );
		}
	}

	@Test
	void rejectsTargetsSplitAcrossTables() {
		try ( var registry = ServiceRegistryUtil.serviceRegistryBuilder().build() ) {
			assertThatThrownBy( () -> MetadataBuildingTestHelper.buildMetadata( registry, Target.class, SplitOwner.class ) )
					.isInstanceOf( MappingException.class );
		}
	}

	@Entity(name = "InvalidFkTarget")
	@Table(name = "invalid_fk_target")
	@SecondaryTable(name = "invalid_fk_first")
	@SecondaryTable(name = "invalid_fk_second")
	static class Target {
		@Id
		Long id;
		@Column(name = "code", table = "invalid_fk_first", unique = true)
		Long firstCode;
		@Column(name = "code", table = "invalid_fk_second", unique = true)
		Long secondCode;
		@Column(name = "other_code", table = "invalid_fk_second")
		Long otherCode;
	}

	@Entity(name = "AmbiguousFkOwner")
	static class AmbiguousOwner {
		@Id
		Long id;
		@ManyToOne
		@JoinColumn(name = "target_code", referencedColumnName = "code")
		Target target;
	}

	@Entity(name = "DuplicateFkOwner")
	static class DuplicateOwner {
		@Id
		Long id;
		@ManyToOne
		@JoinColumns({
				@JoinColumn(name = "first_code", referencedColumnName = "code"),
				@JoinColumn(name = "second_code", referencedColumnName = "code")
		})
		Target target;
	}

	@Entity(name = "MissingFkOwner")
	static class MissingOwner {
		@Id
		Long id;
		@ManyToOne
		@JoinColumn(name = "target_code", referencedColumnName = "absent_column")
		Target target;
	}

	@Entity(name = "SplitFkOwner")
	static class SplitOwner {
		@Id
		Long id;
		@ManyToOne
		@JoinColumns({
				@JoinColumn(name = "target_id", referencedColumnName = "id"),
				@JoinColumn(name = "target_other_code", referencedColumnName = "other_code")
		})
		Target target;
	}
}
