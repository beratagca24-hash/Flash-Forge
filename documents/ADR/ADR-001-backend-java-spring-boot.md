# ADR-001 — Backend Dili ve Framework Seçimi

- **Durum:** Accepted (başlangıç kararı)
- **Tarih:** 21.12.2026
- **Karar sahipleri:** Proje geliştiricisi

## Bağlam

FlashForge, transaction, concurrency, stok tutarlılığı, REST API ve asenkron işleme konularını içeren bir backend bitirme projesidir. Geliştiricinin Java, C#, C++ ve web temelleri bulunmaktadır; Java ve C# arasında Java + Spring Boot tercih edilmiştir.

## Karar

Backend dili **Java 25 LTS**, framework **Spring Boot 4.2.x** olacaktır. Kesin patch sürümleri proje iskeleti oluşturulurken uyumluluk kontrolü ile sabitlenecektir.

## Alternatifler

- C# + ASP.NET Core: Güçlü alternatif; geliştiricinin aşinalığına göre yeniden değerlendirilebilir.
- Go: Concurrency ve cloud sistemleri için uygun; ancak geliştiricinin yeni dil öğrenme maliyeti ilk aşamada gereksiz.

## Gerekçeler

- Java bilgisi üzerine Spring ekosistemi öğrenilebilir.
- Spring Boot REST, validation, dependency injection, transaction, security ve testing ekosistemi sağlar.
- Büyük ölçekli kurumsal backend sistemleri için ilgili kavramları uygulamalı geliştirmeye elverişlidir.
- Asıl öğrenme hedefi yeni dilin sözdizimi değil; veritabanı tutarlılığı ve backend mühendisliğidir.

## Sonuçlar

- Java/Spring Boot sürüm uyumluluğu kurulumda doğrulanmalıdır.
- Maven Wrapper kullanılacaktır.
- Spring'in varsayılan soyutlamaları gerektiğinde JDBC/native SQL ile tamamlanacaktır.
