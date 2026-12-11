# AuxProtect
Wiki: https://github.com/ks-hl/AuxProtect/wiki
Setup, commands, permissions and database guides (including /ap import and /ap export) are on the wiki.

## Building
Building needs JDK 25 (`mvn clean package`). The plugin itself runs on Java 17 or newer.

## API
[![](https://jitpack.io/v/ks-hl/AuxProtect.svg)](https://jitpack.io/#ks-hl/AuxProtect)
`AuxProtect_Core` has the API (`AuxProtectAPI`, `DbEntry`); add `AuxProtect_Spigot` for `SpigotDbEntry` and `AuxProtectSpigot.getLabel`.
### Maven
```
  <repository>
      <id>jitpack.io</id>
      <url>https://jitpack.io</url>
  </repository>
  
  <dependency>
      <groupId>com.github.ks-hl.AuxProtect</groupId>
      <artifactId>AuxProtect_Core</artifactId>
      <version>1.4-pre.1</version>
      <scope>provided</scope>
  </dependency>
  <dependency>
      <groupId>com.github.ks-hl.AuxProtect</groupId>
      <artifactId>AuxProtect_Spigot</artifactId>
      <version>1.4-pre.1</version>
      <scope>provided</scope>
  </dependency>
```
### Gradle
```
maven { url 'https://jitpack.io' }

compileOnly 'com.github.ks-hl.AuxProtect:AuxProtect_Core:1.4-pre.1'
compileOnly 'com.github.ks-hl.AuxProtect:AuxProtect_Spigot:1.4-pre.1'
```

## Contributors
Thank you for considering helping out. :)
Please base any PRs off of the `develop` branch.
### Formatting
- Ask, before you work on a PR, if the change is something I would implement. I don't want you to waste time if it's not something I want added.
- Please only change code that is necessary to your PR.
- Do not use wildcard imports. (e.g. `java.util.*`)
- Try to match the formatting of the rest of the code. (IntelliJ default autoformat with the exception of wildcard imports)
