CREATE TABLE `auxprotect_abandoned` ( `time` bigint(20) DEFAULT NULL, `uid` int(11) DEFAULT NULL, `action_id` smallint(6) DEFAULT NULL, `world_id` smallint(6) DEFAULT NULL, `x` int(11) DEFAULT NULL, `y` smallint(6) DEFAULT NULL, `z` int(11) DEFAULT NULL, `target_id` int(11) DEFAULT NULL, UNIQUE KEY `uidx_auxprotect_abandoned_time` (`time`) ) ENGINE=InnoDB DEFAULT CHARSET=latin1 COLLATE=latin1_swedish_ci
CREATE TABLE `auxprotect_api` ( `time` bigint(20) DEFAULT NULL, `uid` int(11) DEFAULT NULL, `action_id` smallint(6) DEFAULT NULL, `world_id` smallint(6) DEFAULT NULL, `x` int(11) DEFAULT NULL, `y` smallint(6) DEFAULT NULL, `z` int(11) DEFAULT NULL, `target_id` int(11) DEFAULT NULL, `data` longtext DEFAULT NULL, UNIQUE KEY `uidx_auxprotect_api_time` (`time`), KEY `idx_auxprotect_api_action_uid` (`action_id`,`uid`), KEY `idx_auxprotect_api_action_xz` (`action_id`,`x`,`z`), KEY `idx_auxprotect_api_action_target` (`action_id`,`target_id`) ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci
CREATE TABLE `auxprotect_api_actions` ( `name` varchar(255) DEFAULT NULL, `nid` smallint(6) DEFAULT NULL, `pid` smallint(6) DEFAULT NULL, `ntext` varchar(255) DEFAULT NULL, `ptext` varchar(255) DEFAULT NULL ) ENGINE=InnoDB DEFAULT CHARSET=latin1 COLLATE=latin1_swedish_ci
CREATE TABLE `auxprotect_chat` ( `time` bigint(20) DEFAULT NULL, `uid` int(11) DEFAULT NULL, `world_id` smallint(6) DEFAULT NULL, `x` int(11) DEFAULT NULL, `y` smallint(6) DEFAULT NULL, `z` int(11) DEFAULT NULL, `data` longtext DEFAULT NULL, `target_id` int(11) DEFAULT NULL, UNIQUE KEY `uidx_auxprotect_chat_time` (`time`), KEY `idx_auxprotect_chat_action_uid` (`uid`), KEY `idx_auxprotect_chat_action_xz` (`x`,`z`), KEY `idx_auxprotect_chat_action_target` (`target_id`) ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci
INSERT INTO `auxprotect_chat` VALUES (179701630902900000,7,1,0,-60,-7,'hello one',NULL)
INSERT INTO `auxprotect_chat` VALUES (179701631002200000,7,1,0,-60,-7,'hello two',NULL)
INSERT INTO `auxprotect_chat` VALUES (179701631102300000,7,1,0,-60,-7,'hello three',NULL)
CREATE TABLE `auxprotect_commands` ( `time` bigint(20) DEFAULT NULL, `uid` int(11) DEFAULT NULL, `world_id` smallint(6) DEFAULT NULL, `x` int(11) DEFAULT NULL, `y` smallint(6) DEFAULT NULL, `z` int(11) DEFAULT NULL, `target` longtext DEFAULT NULL, UNIQUE KEY `uidx_auxprotect_commands_time` (`time`), KEY `idx_auxprotect_commands_action_uid` (`uid`), KEY `idx_auxprotect_commands_action_xz` (`x`,`z`) ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci
INSERT INTO `auxprotect_commands` VALUES (179701631202500000,7,1,0,-60,-7,'/list')
INSERT INTO `auxprotect_commands` VALUES (179701631302400000,7,1,0,-60,-7,'/help')
INSERT INTO `auxprotect_commands` VALUES (179701631402400000,7,1,0,-60,-7,'/plugins')
CREATE TABLE `auxprotect_enum_ids` ( `value` varchar(255) DEFAULT NULL, `id` int(11) NOT NULL AUTO_INCREMENT, PRIMARY KEY (`id`), UNIQUE KEY `value` (`value`), UNIQUE KEY `uniq_auxprotect_enum_ids_value` (`value`) ) ENGINE=InnoDB DEFAULT CHARSET=latin1 COLLATE=latin1_swedish_ci
CREATE TABLE `auxprotect_invblob` ( `blobid` bigint(20) DEFAULT NULL, `ablob` mediumblob DEFAULT NULL, `hash` int(11) DEFAULT NULL, KEY `idx_auxprotect_invblob_blobid` (`blobid`), KEY `idx_auxprotect_invblob_hash` (`hash`) ) ENGINE=InnoDB DEFAULT CHARSET=latin1 COLLATE=latin1_swedish_ci
INSERT INTO `auxprotect_invblob` VALUES (1,0xACED00057372001A6F72672E62756B6B69742E7574696C2E696F2E57726170706572F25047ECF1126F050200014C00036D617074000F4C6A6176612F7574696C2F4D61703B787073720035636F6D2E676F6F676C652E636F6D6D6F6E2E636F6C6C6563742E496D6D757461626C654D61702453657269616C697A6564466F726D00000000000000000200024C00046B6579737400124C6A6176612F6C616E672F4F626A6563743B4C000676616C75657371007E00047870757200135B4C6A6176612E6C616E672E4F626A6563743B90CE589F1073296C0200007870000000037400023D3D74000176740004747970657571007E00060000000374001E6F72672E62756B6B69742E696E76656E746F72792E4974656D537461636B737200116A6176612E6C616E672E496E746567657212E2A0A4F781873802000149000576616C7565787200106A6176612E6C616E672E4E756D62657286AC951D0B94E08B020000787000000D8974000E5457495354494E475F56494E4553,1398720286)
INSERT INTO `auxprotect_invblob` VALUES (2,0xACED0005770400000024707070707070707070707070707070707070707070707070707070707070707070707070770400000004707070707704000000017077040000001B707070707070707070707070707070707070707070707070707070770400000000,1810991196)
INSERT INTO `auxprotect_invblob` VALUES (3,0xACED00057704000000247372001A6F72672E62756B6B69742E7574696C2E696F2E57726170706572F25047ECF1126F050200014C00036D617074000F4C6A6176612F7574696C2F4D61703B787073720035636F6D2E676F6F676C652E636F6D6D6F6E2E636F6C6C6563742E496D6D757461626C654D61702453657269616C697A6564466F726D00000000000000000200024C00046B6579737400124C6A6176612F6C616E672F4F626A6563743B4C000676616C75657371007E00047870757200135B4C6A6176612E6C616E672E4F626A6563743B90CE589F1073296C0200007870000000047400023D3D7400017674000474797065740006616D6F756E747571007E00060000000474001E6F72672E62756B6B69742E696E76656E746F72792E4974656D537461636B737200116A6176612E6C616E672E496E746567657212E2A0A4F781873802000149000576616C7565787200106A6176612E6C616E672E4E756D62657286AC951D0B94E08B020000787000000D897400074449414D4F4E447371007E000E000000057371007E00007371007E00037571007E00060000000471007E000871007E000971007E000A71007E000B7571007E00060000000471007E000D7371007E000E00000D897400074F414B5F4C4F477371007E000E000000037371007E00007371007E00037571007E00060000000471007E000871007E000971007E000A71007E000B7571007E00060000000471007E000D7371007E000E00000D8974000B434F42424C4553544F4E457371007E000E00000002707070707070707070707070707070707070707070707070707070707070707070770400000004707070707704000000017077040000001B707070707070707070707070707070707070707070707070707070770400000000,729499821)
CREATE TABLE `auxprotect_invdiff` ( `time` bigint(20) NOT NULL, `uid` int(11) NOT NULL, `slot` int(11) NOT NULL, `qty` int(11) DEFAULT NULL, `blobid` bigint(20) DEFAULT NULL, `damage` int(11) DEFAULT NULL, PRIMARY KEY (`uid`,`time`,`slot`), KEY `idx_auxprotect_invdiff_time_uid` (`time`,`uid`) ) ENGINE=InnoDB DEFAULT CHARSET=latin1 COLLATE=latin1_swedish_ci
CREATE TABLE `auxprotect_invdiffblob` ( `blobid` bigint(20) DEFAULT NULL, `ablob` mediumblob DEFAULT NULL, `hash` int(11) DEFAULT NULL, KEY `idx_auxprotect_invdiffblob_blobid` (`blobid`), KEY `idx_auxprotect_invdiffblob_hash` (`hash`) ) ENGINE=InnoDB DEFAULT CHARSET=latin1 COLLATE=latin1_swedish_ci
CREATE TABLE `auxprotect_inventory` ( `time` bigint(20) DEFAULT NULL, `uid` int(11) DEFAULT NULL, `action_id` smallint(6) DEFAULT NULL, `world_id` smallint(6) DEFAULT NULL, `x` int(11) DEFAULT NULL, `y` smallint(6) DEFAULT NULL, `z` int(11) DEFAULT NULL, `target_id` int(11) DEFAULT NULL, `data` longtext DEFAULT NULL, `blobid` bigint(20) DEFAULT NULL, `qty` int(11) DEFAULT NULL, `damage` int(11) DEFAULT NULL, UNIQUE KEY `uidx_auxprotect_inventory_time` (`time`), KEY `idx_auxprotect_inventory_action_uid` (`action_id`,`uid`), KEY `idx_auxprotect_inventory_action_xz` (`action_id`,`x`,`z`), KEY `idx_auxprotect_inventory_action_target` (`action_id`,`target_id`) ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci
INSERT INTO `auxprotect_inventory` VALUES (179701629956100000,5,1032,0,-41,102,-3,6,'',1,3,0)
INSERT INTO `auxprotect_inventory` VALUES (179701630499600000,7,1024,1,0,-60,-7,8,'',2,NULL,NULL)
INSERT INTO `auxprotect_inventory` VALUES (179701631806400000,7,1028,1,0,-60,-7,9,'x3',NULL,NULL,NULL)
INSERT INTO `auxprotect_inventory` VALUES (179701632106200000,7,1028,1,0,-60,-7,10,'x2',NULL,NULL,NULL)
INSERT INTO `auxprotect_inventory` VALUES (179701632404600000,7,1024,1,0,-60,-7,11,'',3,NULL,NULL)
INSERT INTO `auxprotect_inventory` VALUES (179701634411100000,5,1032,0,-13,36,43,6,'',1,1,0)
INSERT INTO `auxprotect_inventory` VALUES (179701639006200000,7,1024,1,3,-60,7,12,'',2,NULL,NULL)
CREATE TABLE `auxprotect_lasts` ( `name` smallint(6) NOT NULL, `value` bigint(20) DEFAULT NULL, PRIMARY KEY (`name`) ) ENGINE=InnoDB DEFAULT CHARSET=latin1 COLLATE=latin1_swedish_ci
INSERT INTO `auxprotect_lasts` VALUES (1,NULL)
INSERT INTO `auxprotect_lasts` VALUES (2,NULL)
INSERT INTO `auxprotect_lasts` VALUES (3,NULL)
INSERT INTO `auxprotect_lasts` VALUES (4,1797016460629)
CREATE TABLE `auxprotect_longterm` ( `time` bigint(20) DEFAULT NULL, `uid` int(11) DEFAULT NULL, `action_id` smallint(6) DEFAULT NULL, `target_id` int(11) DEFAULT NULL, UNIQUE KEY `uidx_auxprotect_longterm_time` (`time`), KEY `idx_auxprotect_longterm_action_uid` (`action_id`,`uid`), KEY `idx_auxprotect_longterm_action_target` (`action_id`,`target_id`) ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci
INSERT INTO `auxprotect_longterm` VALUES (179701630503100000,7,769,15)
INSERT INTO `auxprotect_longterm` VALUES (179701630503000000,7,768,16)
CREATE TABLE `auxprotect_lookups` ( `time` bigint(20) NOT NULL, `uid` int(11) DEFAULT NULL, `target` longtext DEFAULT NULL, `data` longtext DEFAULT NULL, PRIMARY KEY (`time`), KEY `idx_auxprotect_lookups_action_uid` (`uid`) ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci
CREATE TABLE `auxprotect_main` ( `time` bigint(20) DEFAULT NULL, `uid` int(11) DEFAULT NULL, `action_id` smallint(6) DEFAULT NULL, `world_id` smallint(6) DEFAULT NULL, `x` int(11) DEFAULT NULL, `y` smallint(6) DEFAULT NULL, `z` int(11) DEFAULT NULL, `target_id` int(11) DEFAULT NULL, `data` longtext DEFAULT NULL, UNIQUE KEY `uidx_auxprotect_main_time` (`time`), KEY `idx_auxprotect_main_action_uid` (`action_id`,`uid`), KEY `idx_auxprotect_main_action_xz` (`action_id`,`x`,`z`), KEY `idx_auxprotect_main_action_target` (`action_id`,`target_id`) ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci
INSERT INTO `auxprotect_main` VALUES (179701629379600000,1,15,-1,0,0,0,2,'')
INSERT INTO `auxprotect_main` VALUES (179701630499500000,7,5,1,0,-60,-7,16,NULL)
INSERT INTO `auxprotect_main` VALUES (179701632406700000,7,129,1,3,-60,7,0,'')
INSERT INTO `auxprotect_main` VALUES (179701639006200000,7,4,1,3,-60,7,0,'')
INSERT INTO `auxprotect_main` VALUES (179701639016100000,1,14,-1,0,0,0,2,'')
INSERT INTO `auxprotect_main` VALUES (179701579177900000,7,11,0,-8,-60,7,14,'')
INSERT INTO `auxprotect_main` VALUES (179701609177900000,7,10,0,-8,-60,7,14,'')
INSERT INTO `auxprotect_main` VALUES (179701642507000000,1,15,-1,0,0,0,2,'')
INSERT INTO `auxprotect_main` VALUES (179701643233700000,1,14,-1,0,0,0,2,'')
INSERT INTO `auxprotect_main` VALUES (179701645718800000,1,15,-1,0,0,0,2,'')
INSERT INTO `auxprotect_main` VALUES (179701646702600000,1,14,-1,0,0,0,2,'')
CREATE TABLE `auxprotect_migration_tasks` ( `value` int(11) NOT NULL, PRIMARY KEY (`value`) ) ENGINE=InnoDB DEFAULT CHARSET=latin1 COLLATE=latin1_swedish_ci
CREATE TABLE `auxprotect_position` ( `time` bigint(20) DEFAULT NULL, `uid` int(11) DEFAULT NULL, `action_id` smallint(6) DEFAULT NULL, `world_id` smallint(6) DEFAULT NULL, `x` int(11) DEFAULT NULL, `y` smallint(6) DEFAULT NULL, `z` int(11) DEFAULT NULL, `increment` tinyint(4) DEFAULT NULL, `pitch` smallint(6) DEFAULT NULL, `yaw` smallint(6) DEFAULT NULL, `target_id` int(11) DEFAULT NULL, `ablob` mediumblob DEFAULT NULL, UNIQUE KEY `uidx_auxprotect_position_time` (`time`), KEY `idx_auxprotect_position_action_uid` (`action_id`,`uid`), KEY `idx_auxprotect_position_action_xz` (`action_id`,`x`,`z`) ) ENGINE=InnoDB DEFAULT CHARSET=latin1 COLLATE=latin1_swedish_ci
INSERT INTO `auxprotect_position` VALUES (179701630511300000,7,1290,1,0,-60,-7,-124,0,0,0,'')
INSERT INTO `auxprotect_position` VALUES (179701632571100000,7,1290,1,3,-60,7,-124,0,0,0,'')
CREATE TABLE `auxprotect_spam` ( `time` bigint(20) DEFAULT NULL, `uid` int(11) DEFAULT NULL, `action_id` smallint(6) DEFAULT NULL, `world_id` smallint(6) DEFAULT NULL, `x` int(11) DEFAULT NULL, `y` smallint(6) DEFAULT NULL, `z` int(11) DEFAULT NULL, `target_id` int(11) DEFAULT NULL, `data` longtext DEFAULT NULL, UNIQUE KEY `uidx_auxprotect_spam_time` (`time`), KEY `idx_auxprotect_spam_action_uid` (`action_id`,`uid`), KEY `idx_auxprotect_spam_action_xz` (`action_id`,`x`,`z`), KEY `idx_auxprotect_spam_action_target` (`action_id`,`target_id`) ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci
INSERT INTO `auxprotect_spam` VALUES (179701629946300000,3,257,0,-41,102,-3,4,'LAVA, 4.0HP')
INSERT INTO `auxprotect_spam` VALUES (179701629951200000,3,257,0,-41,102,-3,4,'LAVA, 4.0HP')
INSERT INTO `auxprotect_spam` VALUES (179701632404400000,3,261,1,0,-60,-7,7,'KILL, 9.223372036854776E17HP')
INSERT INTO `auxprotect_spam` VALUES (179701632406400000,7,258,1,0,-60,-7,7,'0 items in inventory.')
INSERT INTO `auxprotect_spam` VALUES (179701634401200000,3,257,0,-13,36,43,4,'LAVA, 4.0HP')
INSERT INTO `auxprotect_spam` VALUES (179701634406200000,3,257,0,-13,36,43,4,'LAVA, 4.0HP')
INSERT INTO `auxprotect_spam` VALUES (179701639006700000,7,258,1,3,-60,7,7,'0 items in inventory.')
CREATE TABLE `auxprotect_towny` ( `time` bigint(20) DEFAULT NULL, `uid` int(11) DEFAULT NULL, `action_id` smallint(6) DEFAULT NULL, `world_id` smallint(6) DEFAULT NULL, `x` int(11) DEFAULT NULL, `y` smallint(6) DEFAULT NULL, `z` int(11) DEFAULT NULL, `target_id` int(11) DEFAULT NULL, `data` longtext DEFAULT NULL, UNIQUE KEY `uidx_auxprotect_towny_time` (`time`), KEY `idx_auxprotect_towny_action_uid` (`action_id`,`uid`), KEY `idx_auxprotect_towny_action_xz` (`action_id`,`x`,`z`), KEY `idx_auxprotect_towny_action_target` (`action_id`,`target_id`) ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci
CREATE TABLE `auxprotect_transactions` ( `time` bigint(20) DEFAULT NULL, `uid` int(11) DEFAULT NULL, `action_id` smallint(6) DEFAULT NULL, `world_id` smallint(6) DEFAULT NULL, `x` int(11) DEFAULT NULL, `y` smallint(6) DEFAULT NULL, `z` int(11) DEFAULT NULL, `target_id` int(11) DEFAULT NULL, `data` longtext DEFAULT NULL, `blobid` bigint(20) DEFAULT NULL, `quantity` smallint(6) DEFAULT NULL, `cost` decimal(12,3) DEFAULT NULL, `balance` decimal(15,3) DEFAULT NULL, `target_id2` int(11) DEFAULT NULL, UNIQUE KEY `uidx_auxprotect_transactions_time` (`time`), KEY `idx_auxprotect_transactions_action_uid` (`action_id`,`uid`), KEY `idx_auxprotect_transactions_action_xz` (`action_id`,`x`,`z`), KEY `idx_auxprotect_transactions_action_target` (`action_id`,`target_id`) ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci
INSERT INTO `auxprotect_transactions` VALUES (179701339177900000,7,1501,0,-8,-60,7,13,'',NULL,5,12.500,1234.560,0)
INSERT INTO `auxprotect_transactions` VALUES (179701389177900000,7,1502,0,-8,-60,7,13,'',NULL,64,100.000,5000.000,0)
INSERT INTO `auxprotect_transactions` VALUES (179701439177900000,7,1507,0,-8,-60,7,13,'',NULL,3,30.000,70.000,-1)
INSERT INTO `auxprotect_transactions` VALUES (179701489177900000,7,1505,0,-8,-60,7,13,'',NULL,2,20.000,80.000,0)
CREATE TABLE `auxprotect_transactions_blob` ( `blobid` bigint(20) DEFAULT NULL, `ablob` mediumblob DEFAULT NULL, `hash` int(11) DEFAULT NULL, KEY `idx_auxprotect_transactions_blob_blobid` (`blobid`), KEY `idx_auxprotect_transactions_blob_hash` (`hash`) ) ENGINE=InnoDB DEFAULT CHARSET=latin1 COLLATE=latin1_swedish_ci
CREATE TABLE `auxprotect_uids` ( `value` varchar(200) DEFAULT NULL, `id` int(11) NOT NULL AUTO_INCREMENT, PRIMARY KEY (`id`), UNIQUE KEY `value` (`value`) ) ENGINE=InnoDB AUTO_INCREMENT=18 DEFAULT CHARSET=latin1 COLLATE=latin1_swedish_ci
INSERT INTO `auxprotect_uids` VALUES ('#console',1)
INSERT INTO `auxprotect_uids` VALUES ('#dropped_item',4)
INSERT INTO `auxprotect_uids` VALUES ('#env',3)
INSERT INTO `auxprotect_uids` VALUES ('#lava',5)
INSERT INTO `auxprotect_uids` VALUES ('$6eb9c426-5ed5-3d15-bd77-a7501ec87576',7)
INSERT INTO `auxprotect_uids` VALUES ('127.0.0.1',16)
INSERT INTO `auxprotect_uids` VALUES ('auxprotect',2)
INSERT INTO `auxprotect_uids` VALUES ('cobblestone',10)
INSERT INTO `auxprotect_uids` VALUES ('death',11)
INSERT INTO `auxprotect_uids` VALUES ('diamond',13)
INSERT INTO `auxprotect_uids` VALUES ('Heliosares',15)
INSERT INTO `auxprotect_uids` VALUES ('join',8)
INSERT INTO `auxprotect_uids` VALUES ('lava_bucket',14)
INSERT INTO `auxprotect_uids` VALUES ('oak_log',9)
INSERT INTO `auxprotect_uids` VALUES ('quit',12)
INSERT INTO `auxprotect_uids` VALUES ('twisting_vines',6)
CREATE TABLE `auxprotect_userdata_pendinv` ( `time` bigint(20) DEFAULT NULL, `uid` int(11) NOT NULL, `pending` mediumblob DEFAULT NULL, PRIMARY KEY (`uid`) ) ENGINE=InnoDB DEFAULT CHARSET=latin1 COLLATE=latin1_swedish_ci
CREATE TABLE `auxprotect_version` ( `time` bigint(20) DEFAULT NULL, `version` int(11) DEFAULT NULL ) ENGINE=InnoDB DEFAULT CHARSET=latin1 COLLATE=latin1_swedish_ci
INSERT INTO `auxprotect_version` VALUES (1797016294093,12)
INSERT INTO `auxprotect_version` VALUES (1797016425507,13)
INSERT INTO `auxprotect_version` VALUES (1797016425871,14)
INSERT INTO `auxprotect_version` VALUES (1797016425887,15)
INSERT INTO `auxprotect_version` VALUES (1797016459957,20)
INSERT INTO `auxprotect_version` VALUES (1797016460027,21)
INSERT INTO `auxprotect_version` VALUES (1797016460074,22)
CREATE TABLE `auxprotect_worlds` ( `name` varchar(255) DEFAULT NULL, `wid` smallint(6) DEFAULT NULL ) ENGINE=InnoDB DEFAULT CHARSET=latin1 COLLATE=latin1_swedish_ci
INSERT INTO `auxprotect_worlds` VALUES ('world_nether',0)
INSERT INTO `auxprotect_worlds` VALUES ('world',1)
CREATE TABLE `auxprotect_xray` ( `time` bigint(20) DEFAULT NULL, `uid` int(11) DEFAULT NULL, `world_id` smallint(6) DEFAULT NULL, `x` int(11) DEFAULT NULL, `y` smallint(6) DEFAULT NULL, `z` int(11) DEFAULT NULL, `target_id` int(11) DEFAULT NULL, `rating` smallint(6) DEFAULT NULL, `data` longtext DEFAULT NULL, UNIQUE KEY `uidx_auxprotect_xray_time` (`time`) ) ENGINE=InnoDB DEFAULT CHARSET=latin1 COLLATE=latin1_swedish_ci
