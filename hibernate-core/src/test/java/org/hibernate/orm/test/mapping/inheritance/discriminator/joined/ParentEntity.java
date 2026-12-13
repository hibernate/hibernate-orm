package org.hibernate.orm.test.mapping.inheritance.discriminator.joined;

/**
 * @author Chris Cranford
  * @author Steve Ebersole
 */
public abstract class ParentEntity {
	private Integer id;
	private String type;

	ParentEntity() {

	}

	ParentEntity(Integer id) {
		this.id = id;
	}

	public Integer getId() {
		return id;
	}

	public void setId(Integer id) {
		this.id = id;
	}

	public String getType() {
		return type;
	}

	public void setType(String type) {
		this.type = type;
	}
}
