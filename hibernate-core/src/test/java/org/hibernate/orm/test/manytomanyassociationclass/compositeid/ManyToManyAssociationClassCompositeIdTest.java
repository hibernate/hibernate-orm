package org.hibernate.orm.test.manytomanyassociationclass.compositeid;

import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.DomainModelScope;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.mapping.Component;
import org.junit.jupiter.api.BeforeAll;

import static org.assertj.core.api.Assertions.assertThat;
import org.hibernate.orm.test.manytomanyassociationclass.AbstractManyToManyAssociationClassTest;
import org.hibernate.orm.test.manytomanyassociationclass.Group;
import org.hibernate.orm.test.manytomanyassociationclass.Membership;
import org.hibernate.orm.test.manytomanyassociationclass.User;

/**
 * Tests on many-to-many association using an association class with a composite ID containing
 * the IDs from the associated entities.
 *
 * @author Gail Badner
 */
@DomainModel(
		xmlMappings = "org/hibernate/orm/test/manytomanyassociationclass/compositeid/Mappings.orm.xml"
)
public class ManyToManyAssociationClassCompositeIdTest extends AbstractManyToManyAssociationClassTest {

	@BeforeAll
	@Jira("https://hibernate.atlassian.net/browse/HHH-20497")
	static void verifyExplicitEmbeddedIdTarget(DomainModelScope scope) {
		final var identifier = (Component) scope.getDomainModel()
				.getEntityBinding( MembershipWithCompositeId.class.getName() ).getIdentifier();
		assertThat( identifier.getComponentClass() ).isEqualTo( MembershipWithCompositeId.Id.class );
		assertThat( identifier.getColumnSpan() ).isEqualTo( 2 );
	}

	@Override
	public Membership createMembership(String name) {
		return new MembershipWithCompositeId( name );
	}

	@Override
	public void deleteMembership(User u, Group g, Membership ug) {
		if ( u == null || g == null ) {
			throw new IllegalArgumentException();
		}
		u.getMemberships().remove( ug );
		g.getMemberships().remove( ug );
		ug.setId( null );
	}

}
