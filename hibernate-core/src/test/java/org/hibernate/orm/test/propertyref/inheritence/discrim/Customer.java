package org.hibernate.orm.test.propertyref.inheritence.discrim;


/**
 * @author Gavin King
  * @author Steve Ebersole
 */
public class Customer extends Person {
	private String customerId;

	public String getCustomerId() {
		return customerId;
	}

	public void setCustomerId(String customerId) {
		this.customerId = customerId;
	}

}
