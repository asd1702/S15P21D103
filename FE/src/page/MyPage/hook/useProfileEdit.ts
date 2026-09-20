import { useRef, useState } from "react";
import { ApiError } from "../../../api/apiClient";
import { useAuthStore } from "../../../store/authStore";
import { updateMyProfile, type UserProfile } from "../api/userApi";

const NAME_MAX_LENGTH = 50;
const IMAGE_MAX_LENGTH = 500;

const NAME_REQUIRED_MESSAGE = "이름을 입력해주세요.";
const NAME_TOO_LONG_MESSAGE = `이름은 ${NAME_MAX_LENGTH}자 이하여야 합니다.`;
const IMAGE_TOO_LONG_MESSAGE = `이미지 주소는 ${IMAGE_MAX_LENGTH}자 이하여야 합니다.`;
const IMAGE_SCHEME_MESSAGE = "이미지 주소는 http:// 또는 https:// 로 시작해야 해요.";
const UPDATE_FAILED_MESSAGE = "프로필을 수정하지 못했어요. 잠시 후 다시 시도해주세요.";

interface InitialProfile {
  name: string;
  profileImg: string;
}

interface Options {
  initial: InitialProfile;
  onUpdated: (profile: UserProfile) => void;
  onClose: () => void;
}

/**
 * 서버는 @Valid 실패를 전부 "잘못된 요청입니다." 하나로 뭉쳐 내려준다.
 * 어느 칸이 틀렸는지 알려주려면 같은 규칙을 여기서 한 번 더 확인해야 한다.
 */
const validate = (name: string, profileImg: string) => {
  if (!name) return NAME_REQUIRED_MESSAGE;
  if (name.length > NAME_MAX_LENGTH) return NAME_TOO_LONG_MESSAGE;
  if (profileImg.length > IMAGE_MAX_LENGTH) return IMAGE_TOO_LONG_MESSAGE;
  if (profileImg && !/^https?:\/\//i.test(profileImg)) return IMAGE_SCHEME_MESSAGE;
  return "";
};

export const useProfileEdit = ({ initial, onUpdated, onClose }: Options) => {
  const updateUser = useAuthStore((state) => state.updateUser);
  const [name, setName] = useState(initial.name);
  const [profileImg, setProfileImg] = useState(initial.profileImg);
  const [error, setError] = useState("");
  const [isSubmitting, setIsSubmitting] = useState(false);
  const submitting = useRef(false);

  const changeName = (value: string) => {
    setName(value);
    setError("");
  };

  const changeProfileImg = (value: string) => {
    setProfileImg(value);
    setError("");
  };

  const submit = async () => {
    if (submitting.current) return;

    const trimmedName = name.trim();
    const trimmedImage = profileImg.trim();

    const message = validate(trimmedName, trimmedImage);
    if (message) {
      setError(message);
      return;
    }

    // PATCH 다 — 바뀐 칸만 싣는다. 보내지 않은 필드는 서버가 건드리지 않는다.
    const patch: { name?: string; profileImg?: string } = {};
    if (trimmedName !== initial.name.trim()) patch.name = trimmedName;
    if (trimmedImage !== initial.profileImg.trim()) patch.profileImg = trimmedImage;

    // 빈 PATCH 는 서버가 400 으로 막는다. 고친 게 없으면 그냥 닫는다.
    if (patch.name === undefined && patch.profileImg === undefined) {
      onClose();
      return;
    }

    submitting.current = true;
    setIsSubmitting(true);
    setError("");

    try {
      const updated = await updateMyProfile(patch);
      onUpdated(updated);
      // 사이드바 등 authStore 를 보는 화면도 같이 갱신한다.
      updateUser({ name: updated.name, profileImg: updated.profileImg });
      onClose();
    } catch (caught) {
      console.error(caught);
      setError(caught instanceof ApiError ? caught.message : UPDATE_FAILED_MESSAGE);
    } finally {
      submitting.current = false;
      setIsSubmitting(false);
    }
  };

  return {
    name,
    profileImg,
    error,
    isSubmitting,
    changeName,
    changeProfileImg,
    submit,
    nameMaxLength: NAME_MAX_LENGTH,
    imageMaxLength: IMAGE_MAX_LENGTH,
  };
};
