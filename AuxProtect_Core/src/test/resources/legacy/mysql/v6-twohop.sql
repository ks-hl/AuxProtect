CREATE TABLE `auxprotect_abandoned` ( `time` bigint(20) DEFAULT NULL, `uid` int(11) DEFAULT NULL, `action_id` smallint(6) DEFAULT NULL, `world_id` smallint(6) DEFAULT NULL, `x` int(11) DEFAULT NULL, `y` smallint(6) DEFAULT NULL, `z` int(11) DEFAULT NULL, `target_id` int(11) DEFAULT NULL, UNIQUE KEY `uidx_auxprotect_abandoned_time` (`time`) ) ENGINE=InnoDB DEFAULT CHARSET=latin1 COLLATE=latin1_swedish_ci
CREATE TABLE `auxprotect_api` ( `time` bigint(20) DEFAULT NULL, `uid` int(11) DEFAULT NULL, `action_id` smallint(6) DEFAULT NULL, `world_id` smallint(6) DEFAULT NULL, `x` int(11) DEFAULT NULL, `y` smallint(6) DEFAULT NULL, `z` int(11) DEFAULT NULL, `target_id` int(11) DEFAULT NULL, `data` longtext DEFAULT NULL, UNIQUE KEY `uidx_auxprotect_api_time` (`time`), KEY `idx_auxprotect_api_action_uid` (`action_id`,`uid`), KEY `idx_auxprotect_api_action_xz` (`action_id`,`x`,`z`), KEY `idx_auxprotect_api_action_target` (`action_id`,`target_id`) ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci
CREATE TABLE `auxprotect_api_actions` ( `name` varchar(255) DEFAULT NULL, `nid` smallint(6) DEFAULT NULL, `pid` smallint(6) DEFAULT NULL, `ntext` varchar(255) DEFAULT NULL, `ptext` varchar(255) DEFAULT NULL ) ENGINE=InnoDB DEFAULT CHARSET=latin1 COLLATE=latin1_swedish_ci
CREATE TABLE `auxprotect_chat` ( `time` bigint(20) DEFAULT NULL, `uid` int(11) DEFAULT NULL, `world_id` smallint(6) DEFAULT NULL, `x` int(11) DEFAULT NULL, `y` smallint(6) DEFAULT NULL, `z` int(11) DEFAULT NULL, `data` longtext DEFAULT NULL, `target_id` int(11) DEFAULT NULL, UNIQUE KEY `uidx_auxprotect_chat_time` (`time`), KEY `idx_auxprotect_chat_action_uid` (`uid`), KEY `idx_auxprotect_chat_action_xz` (`x`,`z`), KEY `idx_auxprotect_chat_action_target` (`target_id`) ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci
CREATE TABLE `auxprotect_commands` ( `time` bigint(20) DEFAULT NULL, `uid` int(11) DEFAULT NULL, `world_id` smallint(6) DEFAULT NULL, `x` int(11) DEFAULT NULL, `y` smallint(6) DEFAULT NULL, `z` int(11) DEFAULT NULL, `target` longtext DEFAULT NULL, UNIQUE KEY `uidx_auxprotect_commands_time` (`time`), KEY `idx_auxprotect_commands_action_uid` (`uid`), KEY `idx_auxprotect_commands_action_xz` (`x`,`z`) ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci
INSERT INTO `auxprotect_commands` VALUES (179701604775500000,1,0,-8,-60,-7,'/list')
INSERT INTO `auxprotect_commands` VALUES (179701604875300000,1,0,-8,-60,-7,'/help')
INSERT INTO `auxprotect_commands` VALUES (179701604975400000,1,0,-8,-60,-7,'/plugins')
CREATE TABLE `auxprotect_enum_ids` ( `value` varchar(255) DEFAULT NULL, `id` int(11) NOT NULL AUTO_INCREMENT, PRIMARY KEY (`id`), UNIQUE KEY `value` (`value`), UNIQUE KEY `uniq_auxprotect_enum_ids_value` (`value`) ) ENGINE=InnoDB DEFAULT CHARSET=latin1 COLLATE=latin1_swedish_ci
CREATE TABLE `auxprotect_invblob` ( `blobid` bigint(255) DEFAULT NULL, `ablob` mediumblob DEFAULT NULL, `hash` int(11) DEFAULT NULL, KEY `idx_auxprotect_invblob_blobid` (`blobid`), KEY `idx_auxprotect_invblob_hash` (`hash`) ) ENGINE=InnoDB DEFAULT CHARSET=latin1 COLLATE=latin1_swedish_ci
INSERT INTO `auxprotect_invblob` VALUES (1797016040727,0xACED0005770400000024707070707070707070707070707070707070707070707070707070707070707070707070770400000004707070707704000000017077040000001B707070707070707070707070707070707070707070707070707070770400000000,NULL)
INSERT INTO `auxprotect_invblob` VALUES (1797016059782,0xACED00057704000000247372001A6F72672E62756B6B69742E7574696C2E696F2E57726170706572F25047ECF1126F050200014C00036D617074000F4C6A6176612F7574696C2F4D61703B787073720035636F6D2E676F6F676C652E636F6D6D6F6E2E636F6C6C6563742E496D6D757461626C654D61702453657269616C697A6564466F726D00000000000000000200024C00046B6579737400124C6A6176612F6C616E672F4F626A6563743B4C000676616C75657371007E00047870757200135B4C6A6176612E6C616E672E4F626A6563743B90CE589F1073296C0200007870000000047400023D3D7400017674000474797065740006616D6F756E747571007E00060000000474001E6F72672E62756B6B69742E696E76656E746F72792E4974656D537461636B737200116A6176612E6C616E672E496E746567657212E2A0A4F781873802000149000576616C7565787200106A6176612E6C616E672E4E756D62657286AC951D0B94E08B020000787000000D897400074449414D4F4E447371007E000E000000057371007E00007371007E00037571007E00060000000471007E000871007E000971007E000A71007E000B7571007E00060000000471007E000D7371007E000E00000D897400074F414B5F4C4F477371007E000E000000037371007E00007371007E00037571007E00060000000471007E000871007E000971007E000A71007E000B7571007E00060000000471007E000D7371007E000E00000D8974000B434F42424C4553544F4E457371007E000E00000002707070707070707070707070707070707070707070707070707070707070707070770400000004707070707704000000017077040000001B707070707070707070707070707070707070707070707070707070770400000000,NULL)
INSERT INTO `auxprotect_invblob` VALUES (1797016125844,0xACED0005770400000024707070707070707070707070707070707070707070707070707070707070707070707070770400000004707070707704000000017077040000001B707070707070707070707070707070707070707070707070707070770400000000,NULL)
CREATE TABLE `auxprotect_invdiff` ( `time` bigint(20) NOT NULL, `uid` int(11) NOT NULL, `slot` int(11) NOT NULL, `qty` int(11) DEFAULT NULL, `blobid` bigint(20) DEFAULT NULL, `damage` int(11) DEFAULT NULL, PRIMARY KEY (`uid`,`time`,`slot`), KEY `idx_auxprotect_invdiff_time_uid` (`time`,`uid`) ) ENGINE=InnoDB DEFAULT CHARSET=latin1 COLLATE=latin1_swedish_ci
CREATE TABLE `auxprotect_invdiffblob` ( `blobid` bigint(20) DEFAULT NULL, `ablob` mediumblob DEFAULT NULL, `hash` int(11) DEFAULT NULL, KEY `idx_auxprotect_invdiffblob_blobid` (`blobid`), KEY `idx_auxprotect_invdiffblob_hash` (`hash`) ) ENGINE=InnoDB DEFAULT CHARSET=latin1 COLLATE=latin1_swedish_ci
CREATE TABLE `auxprotect_inventory` ( `time` bigint(20) DEFAULT NULL, `uid` int(11) DEFAULT NULL, `action_id` smallint(6) DEFAULT NULL, `world_id` smallint(6) DEFAULT NULL, `x` int(11) DEFAULT NULL, `y` smallint(6) DEFAULT NULL, `z` int(11) DEFAULT NULL, `target_id` int(11) DEFAULT NULL, `data` longtext DEFAULT NULL, `hasblob` tinyint(1) DEFAULT NULL, `blobid` bigint(20) DEFAULT NULL, `damage` int(11) DEFAULT NULL, `qty` int(11) DEFAULT NULL, UNIQUE KEY `uidx_auxprotect_inventory_time` (`time`), KEY `idx_auxprotect_inventory_action_uid` (`action_id`,`uid`), KEY `idx_auxprotect_inventory_action_xz` (`action_id`,`x`,`z`), KEY `idx_auxprotect_inventory_action_target` (`action_id`,`target_id`) ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci
INSERT INTO `auxprotect_inventory` VALUES (179701604072700000,1,1024,0,-8,-60,-7,2,'',NULL,1797016040727,NULL,NULL)
INSERT INTO `auxprotect_inventory` VALUES (179701605379400000,1,1028,0,-8,-60,-7,3,'x3',NULL,NULL,NULL,NULL)
INSERT INTO `auxprotect_inventory` VALUES (179701605679300000,1,1028,0,-8,-60,-7,4,'x2',NULL,NULL,NULL,NULL)
INSERT INTO `auxprotect_inventory` VALUES (179701605978200000,1,1024,0,-8,-60,-7,6,'',NULL,1797016059782,NULL,NULL)
INSERT INTO `auxprotect_inventory` VALUES (179701612584400000,1,1024,0,-8,-60,7,7,'',NULL,1797016125844,NULL,NULL)
INSERT INTO `auxprotect_inventory` VALUES (179701554415000000,1,1159,0,-8,-60,7,9,'',NULL,NULL,NULL,NULL)
INSERT INTO `auxprotect_inventory` VALUES (179701584415000000,1,1158,0,-8,-60,7,9,'',NULL,NULL,NULL,NULL)
CREATE TABLE `auxprotect_lasts` ( `name` smallint(6) NOT NULL, `value` bigint(20) DEFAULT NULL, PRIMARY KEY (`name`) ) ENGINE=InnoDB DEFAULT CHARSET=latin1 COLLATE=latin1_swedish_ci
INSERT INTO `auxprotect_lasts` VALUES (1,NULL)
INSERT INTO `auxprotect_lasts` VALUES (2,NULL)
INSERT INTO `auxprotect_lasts` VALUES (3,NULL)
INSERT INTO `auxprotect_lasts` VALUES (4,1797016255168)
CREATE TABLE `auxprotect_longterm` ( `time` bigint(20) DEFAULT NULL, `uid` int(11) DEFAULT NULL, `action_id` smallint(6) DEFAULT NULL, `target_id` int(11) DEFAULT NULL, UNIQUE KEY `uidx_auxprotect_longterm_time` (`time`), KEY `idx_auxprotect_longterm_action_uid` (`action_id`,`uid`), KEY `idx_auxprotect_longterm_action_target` (`action_id`,`target_id`) ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci
INSERT INTO `auxprotect_longterm` VALUES (179701604075900000,1,768,13)
INSERT INTO `auxprotect_longterm` VALUES (179701604076000000,1,769,12)
CREATE TABLE `auxprotect_lookups` ( `time` bigint(20) NOT NULL, `uid` int(11) DEFAULT NULL, `target` longtext DEFAULT NULL, `data` longtext DEFAULT NULL, PRIMARY KEY (`time`), KEY `idx_auxprotect_lookups_action_uid` (`uid`) ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci
CREATE TABLE `auxprotect_main` ( `time` bigint(20) DEFAULT NULL, `uid` int(11) DEFAULT NULL, `action_id` smallint(6) DEFAULT NULL, `world_id` smallint(6) DEFAULT NULL, `x` int(11) DEFAULT NULL, `y` smallint(6) DEFAULT NULL, `z` int(11) DEFAULT NULL, `target_id` int(11) DEFAULT NULL, `data` longtext DEFAULT NULL, UNIQUE KEY `uidx_auxprotect_main_time` (`time`), KEY `idx_auxprotect_main_action_uid` (`action_id`,`uid`), KEY `idx_auxprotect_main_action_xz` (`action_id`,`x`,`z`), KEY `idx_auxprotect_main_action_target` (`action_id`,`target_id`) ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci
INSERT INTO `auxprotect_main` VALUES (179701604072500000,1,5,0,-8,-60,-7,13,NULL)
INSERT INTO `auxprotect_main` VALUES (179701605979900000,1,129,0,-8,-60,7,0,'')
INSERT INTO `auxprotect_main` VALUES (179701612584300000,1,4,0,-8,-60,7,0,'')
INSERT INTO `auxprotect_main` VALUES (179701618169500000,10,15,-1,0,0,0,11,'')
INSERT INTO `auxprotect_main` VALUES (179701620717000000,10,14,-1,0,0,0,11,'')
INSERT INTO `auxprotect_main` VALUES (179701625116700000,10,15,-1,0,0,0,11,'')
INSERT INTO `auxprotect_main` VALUES (179701626050300000,10,14,-1,0,0,0,11,'')
CREATE TABLE `auxprotect_migration_tasks` ( `value` int(11) NOT NULL, PRIMARY KEY (`value`) ) ENGINE=InnoDB DEFAULT CHARSET=latin1 COLLATE=latin1_swedish_ci
CREATE TABLE `auxprotect_position` ( `time` bigint(20) DEFAULT NULL, `uid` int(11) DEFAULT NULL, `action_id` smallint(6) DEFAULT NULL, `world_id` smallint(6) DEFAULT NULL, `x` int(11) DEFAULT NULL, `y` smallint(6) DEFAULT NULL, `z` int(11) DEFAULT NULL, `pitch` smallint(6) DEFAULT NULL, `yaw` smallint(6) DEFAULT NULL, `target_id` int(11) DEFAULT NULL, `ablob` mediumblob DEFAULT NULL, `increment` tinyint(4) DEFAULT NULL, UNIQUE KEY `uidx_auxprotect_position_time` (`time`), KEY `idx_auxprotect_position_action_uid` (`action_id`,`uid`), KEY `idx_auxprotect_position_action_xz` (`action_id`,`x`,`z`) ) ENGINE=InnoDB DEFAULT CHARSET=latin1 COLLATE=latin1_swedish_ci
INSERT INTO `auxprotect_position` VALUES (179701604075400000,1,1290,0,-8,-60,-7,0,0,0,NULL,0)
INSERT INTO `auxprotect_position` VALUES (179701606149200000,1,1290,0,-8,-60,7,0,0,0,NULL,0)
CREATE TABLE `auxprotect_spam` ( `time` bigint(20) DEFAULT NULL, `uid` int(11) DEFAULT NULL, `action_id` smallint(6) DEFAULT NULL, `world_id` smallint(6) DEFAULT NULL, `x` int(11) DEFAULT NULL, `y` smallint(6) DEFAULT NULL, `z` int(11) DEFAULT NULL, `target_id` int(11) DEFAULT NULL, `data` longtext DEFAULT NULL, UNIQUE KEY `uidx_auxprotect_spam_time` (`time`), KEY `idx_auxprotect_spam_action_uid` (`action_id`,`uid`), KEY `idx_auxprotect_spam_action_xz` (`action_id`,`x`,`z`), KEY `idx_auxprotect_spam_action_target` (`action_id`,`target_id`) ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci
INSERT INTO `auxprotect_spam` VALUES (179701605977400000,5,261,0,-8,-60,-7,1,'KILL, 9.223372036854776E17HP')
INSERT INTO `auxprotect_spam` VALUES (179701605979500000,1,258,0,-8,-60,-7,1,'0 items in inventory.')
INSERT INTO `auxprotect_spam` VALUES (179701612585000000,1,258,0,-8,-60,7,1,'0 items in inventory.')
CREATE TABLE `auxprotect_towny` ( `time` bigint(20) DEFAULT NULL, `uid` int(11) DEFAULT NULL, `action_id` smallint(6) DEFAULT NULL, `world_id` smallint(6) DEFAULT NULL, `x` int(11) DEFAULT NULL, `y` smallint(6) DEFAULT NULL, `z` int(11) DEFAULT NULL, `target_id` int(11) DEFAULT NULL, `data` longtext DEFAULT NULL, UNIQUE KEY `uidx_auxprotect_towny_time` (`time`), KEY `idx_auxprotect_towny_action_uid` (`action_id`,`uid`), KEY `idx_auxprotect_towny_action_xz` (`action_id`,`x`,`z`), KEY `idx_auxprotect_towny_action_target` (`action_id`,`target_id`) ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci
CREATE TABLE `auxprotect_transactions` ( `time` bigint(20) DEFAULT NULL, `uid` int(11) DEFAULT NULL, `action_id` smallint(6) DEFAULT NULL, `world_id` smallint(6) DEFAULT NULL, `x` int(11) DEFAULT NULL, `y` smallint(6) DEFAULT NULL, `z` int(11) DEFAULT NULL, `target_id` int(11) DEFAULT NULL, `data` longtext DEFAULT NULL, `blobid` bigint(20) DEFAULT NULL, `quantity` smallint(6) DEFAULT NULL, `cost` decimal(12,3) DEFAULT NULL, `balance` decimal(15,3) DEFAULT NULL, `target_id2` int(11) DEFAULT NULL, UNIQUE KEY `uidx_auxprotect_transactions_time` (`time`), KEY `idx_auxprotect_transactions_action_uid` (`action_id`,`uid`), KEY `idx_auxprotect_transactions_action_xz` (`action_id`,`x`,`z`), KEY `idx_auxprotect_transactions_action_target` (`action_id`,`target_id`) ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci
INSERT INTO `auxprotect_transactions` VALUES (179701314415000000,1,1501,0,-8,-60,7,8,'',NULL,5,12.500,1234.560,0)
INSERT INTO `auxprotect_transactions` VALUES (179701364415000000,1,1502,0,-8,-60,7,8,'',NULL,64,100.000,5000.000,0)
INSERT INTO `auxprotect_transactions` VALUES (179701414415000000,1,1507,0,-8,-60,7,8,'',NULL,3,30.000,70.000,-1)
INSERT INTO `auxprotect_transactions` VALUES (179701464415000000,1,1505,0,-8,-60,7,8,'',NULL,2,20.000,80.000,0)
CREATE TABLE `auxprotect_transactions_blob` ( `blobid` bigint(20) DEFAULT NULL, `ablob` mediumblob DEFAULT NULL, `hash` int(11) DEFAULT NULL, KEY `idx_auxprotect_transactions_blob_blobid` (`blobid`), KEY `idx_auxprotect_transactions_blob_hash` (`hash`) ) ENGINE=InnoDB DEFAULT CHARSET=latin1 COLLATE=latin1_swedish_ci
CREATE TABLE `auxprotect_uids` ( `value` varchar(200) DEFAULT NULL, `id` int(11) NOT NULL AUTO_INCREMENT, PRIMARY KEY (`id`), UNIQUE KEY `value` (`value`) ) ENGINE=InnoDB AUTO_INCREMENT=15 DEFAULT CHARSET=latin1 COLLATE=latin1_swedish_ci
INSERT INTO `auxprotect_uids` VALUES ('#console',10)
INSERT INTO `auxprotect_uids` VALUES ('#env',5)
INSERT INTO `auxprotect_uids` VALUES ('$6eb9c426-5ed5-3d15-bd77-a7501ec87576',1)
INSERT INTO `auxprotect_uids` VALUES ('127.0.0.1',13)
INSERT INTO `auxprotect_uids` VALUES ('auxprotect',11)
INSERT INTO `auxprotect_uids` VALUES ('cobblestone',4)
INSERT INTO `auxprotect_uids` VALUES ('death',6)
INSERT INTO `auxprotect_uids` VALUES ('diamond',8)
INSERT INTO `auxprotect_uids` VALUES ('Heliosares',12)
INSERT INTO `auxprotect_uids` VALUES ('join',2)
INSERT INTO `auxprotect_uids` VALUES ('lava_bucket',9)
INSERT INTO `auxprotect_uids` VALUES ('oak_log',3)
INSERT INTO `auxprotect_uids` VALUES ('quit',7)
CREATE TABLE `auxprotect_userdata_pendinv` ( `time` bigint(20) DEFAULT NULL, `uid` int(11) NOT NULL, `pending` mediumblob DEFAULT NULL, PRIMARY KEY (`uid`) ) ENGINE=InnoDB DEFAULT CHARSET=latin1 COLLATE=latin1_swedish_ci
CREATE TABLE `auxprotect_version` ( `time` bigint(20) DEFAULT NULL, `version` int(11) DEFAULT NULL ) ENGINE=InnoDB DEFAULT CHARSET=latin1 COLLATE=latin1_swedish_ci
INSERT INTO `auxprotect_version` VALUES (1797016033629,6)
INSERT INTO `auxprotect_version` VALUES (1797016182149,7)
INSERT INTO `auxprotect_version` VALUES (1797016182312,8)
INSERT INTO `auxprotect_version` VALUES (1797016182343,9)
INSERT INTO `auxprotect_version` VALUES (1797016182344,10)
INSERT INTO `auxprotect_version` VALUES (1797016182374,11)
INSERT INTO `auxprotect_version` VALUES (1797016182378,12)
INSERT INTO `auxprotect_version` VALUES (1797016182458,13)
INSERT INTO `auxprotect_version` VALUES (1797016182801,14)
INSERT INTO `auxprotect_version` VALUES (1797016182815,15)
INSERT INTO `auxprotect_version` VALUES (1797016254486,20)
INSERT INTO `auxprotect_version` VALUES (1797016254568,21)
INSERT INTO `auxprotect_version` VALUES (1797016254622,22)
CREATE TABLE `auxprotect_worlds` ( `name` varchar(255) DEFAULT NULL, `wid` smallint(6) DEFAULT NULL ) ENGINE=InnoDB DEFAULT CHARSET=latin1 COLLATE=latin1_swedish_ci
INSERT INTO `auxprotect_worlds` VALUES ('world',0)
CREATE TABLE `auxprotect_xray` ( `time` bigint(20) DEFAULT NULL, `uid` int(11) DEFAULT NULL, `world_id` smallint(6) DEFAULT NULL, `x` int(11) DEFAULT NULL, `y` smallint(6) DEFAULT NULL, `z` int(11) DEFAULT NULL, `target_id` int(11) DEFAULT NULL, `rating` smallint(6) DEFAULT NULL, `data` longtext DEFAULT NULL, UNIQUE KEY `uidx_auxprotect_xray_time` (`time`) ) ENGINE=InnoDB DEFAULT CHARSET=latin1 COLLATE=latin1_swedish_ci
