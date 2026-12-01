package com.project.eshop_refact.domain.product;

import com.project.eshop_refact.global.exception.BusinessException;
import com.project.eshop_refact.global.exception.ErrorCode;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Check;
import org.hibernate.annotations.ColumnDefault;

/**
 * 상품(Product) 도메인 엔티티
 */
@Entity
@Getter
@NoArgsConstructor
@Table(name = "products")
@Check(name = "chk_products_stock_nonnegative", constraints = "stock_quantity >= 0")
public class Product {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private String name;

    @Column(nullable = false)
    private int price;

    @Column(nullable = false)
    private int stockQuantity;

    /**
     * 낙관적 버전
     * 상품 락 밖의 가격 변경이나 락 장애로 겹친 쓰기가 오래된 재고·가격으로 행을 덮어쓰지 못하게 합니다.
     * 기존 테이블에 컬럼이 추가될 때 기존 행도 유효한 버전을 갖도록 기본값을 둡니다.
     */
    @Version
    @ColumnDefault("0")
    @Column(nullable = false)
    private long version;

    public Product(String name, int price, int stockQuantity) {
        this.name = name;
        this.price = price;
        this.stockQuantity = stockQuantity;
    }

    /**
     * 재고 증가
     */
    public void addStock(int quantity) {
        if (quantity <= 0) {
            throw new BusinessException(ErrorCode.INVALID_INPUT_VALUE);
        }
        this.stockQuantity += quantity;
    }

    /**
     * 재고 차감
     * 도메인 규칙에 따라 차감 후 잔여 재고가 0 미만이 될 경우 비즈니스 예외를 발생시킵니다.
     */
    public void removeStock(int quantity) {
        int restStock = this.stockQuantity - quantity;
        if (restStock < 0) {
            throw new BusinessException(ErrorCode.OUT_OF_STOCK);
        }
        this.stockQuantity = restStock;
    }

    /**
     * 상품 가격 업데이트
     */
    public void updatePrice(int newPrice){
        if (newPrice < 0) {
            throw new BusinessException(ErrorCode.INVALID_INPUT_VALUE);
        }
        this.price = newPrice;
    }
}

