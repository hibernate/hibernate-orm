package org.hibernate.orm.test.ondelete.toone.hbm;

/**
 * @author Vlad Mihalcea
  * @author Steve Ebersole
 */
public class Parent {

	private Long id;

	public Long getId() {
		return id;
	}

	public void setId(Long id) {
		this.id = id;
	}
}
