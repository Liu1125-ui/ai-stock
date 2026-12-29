ALTER TABLE registration_challenge
 DROP CHECK chk_verification_challenge_owner,
 ADD CONSTRAINT chk_verification_challenge_owner CHECK (
    (purpose = 'REGISTER' AND owner_user_id IS NULL AND credential_version IS NULL)
    OR (purpose IN ('EMAIL_CHANGE','PASSWORD_RESET') AND owner_user_id IS NOT NULL AND credential_version IS NOT NULL AND credential_version >= 1)
 );
