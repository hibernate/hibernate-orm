package org.hibernate.orm.test.mapping.inheritance.discriminator.joined;

/**
 * @author Chris Cranford
  * @author Steve Ebersole
 */
public class ChildEntity extends ParentEntity {
	private String name;

	ChildEntity() {

	}

	ChildEntity(Integer id, String name) {
		super( id );
		this.name = name;
	}

	public String getName() {
		return name;
	}

	public void setName(String name) {
		this.name = name;
	}
}
